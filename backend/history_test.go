package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func newHistoryServer(t *testing.T) (*server, string) {
	t.Helper()
	file := filepath.Join(t.TempDir(), "events.json")
	return &server{history: file, events: []Event{}}, file
}

func fileSize(path string) int64 {
	info, err := os.Stat(path)
	if err != nil {
		return 0
	}
	return info.Size()
}

func stamp(d time.Duration) string { return time.Now().Add(d).UTC().Format(time.RFC3339) }

func TestHistoryAppendsOnlyChangedRecords(t *testing.T) {
	s, file := newHistoryServer(t)
	for i := 0; i < 500; i++ {
		s.events = append(s.events, Event{ID: "hook:" + string(rune('a'+i%26)) + stamp(time.Duration(-i)*time.Minute), Source: "Robusta", Title: strings.Repeat("x", 200), Time: stamp(time.Duration(-i) * time.Minute), State: "Activity"})
	}
	if err := s.saveHistory(); err != nil {
		t.Fatal(err)
	}
	snapshot := fileSize(file)
	if snapshot == 0 || fileSize(file+".journal") != 0 {
		t.Fatal("first save must compact into the snapshot")
	}

	// Nothing changed: no write at all.
	s.saveHistory()
	if fileSize(file+".journal") != 0 || s.historyStore.writes.Load() != 1 {
		t.Fatal("unchanged history was written again")
	}

	// One new webhook: the journal grows by one record, not by the whole history.
	s.events = append([]Event{{ID: "new", Source: "UptimeKuma", Title: "Down", Time: stamp(0), State: "Activity"}}, s.events...)
	s.saveHistory()
	journal := fileSize(file + ".journal")
	if journal == 0 || journal > 1024 || fileSize(file) != snapshot {
		t.Fatalf("journal=%d snapshot=%d: expected one small appended record", journal, fileSize(file))
	}
}

func TestHistoryDefersVolatileChanges(t *testing.T) {
	s, file := newHistoryServer(t)
	s.events = []Event{
		{ID: "alert:a", Domain: "Prometheus", State: "Firing", Time: stamp(-time.Hour), LastSeen: stamp(0), Detail: "CPU 91%"},
		{ID: "k8s-uid", Source: "Kubernetes", State: "Observed", Title: "BackOff", Time: stamp(-time.Minute), Detail: "Back-off restarting"},
	}
	s.saveHistory()

	// A collection refreshes LastSeen, the alert summary and the warning's
	// last timestamp: deferred.
	s.events[0].LastSeen = stamp(time.Minute)
	s.events[0].Detail = "CPU 93%"
	s.events[1].Time = stamp(0)
	s.saveHistory()
	if fileSize(file+".journal") != 0 {
		t.Fatal("volatile-only change was written immediately")
	}

	// A state change is written at once.
	s.events[0].State = "Resolved"
	s.events[0].ResolvedAt = stamp(0)
	s.saveHistory()
	if data, _ := os.ReadFile(file + ".journal"); !strings.Contains(string(data), `"Resolved"`) || strings.Contains(string(data), "k8s-uid") {
		t.Fatalf("expected only the resolved alert in the journal, got %s", data)
	}

	// After the interval the deferred warning timestamp is flushed too.
	s.historyStore.volatileFlushed = time.Now().Add(-historyVolatileInterval - time.Second)
	s.saveHistory()
	if data, _ := os.ReadFile(file + ".journal"); !strings.Contains(string(data), "k8s-uid") {
		t.Fatal("volatile change was never flushed")
	}
}

func TestHistoryJournalSurvivesRestart(t *testing.T) {
	s, file := newHistoryServer(t)
	s.events = []Event{{ID: "a", State: "Activity", Time: stamp(-time.Hour), Title: "first"}}
	s.saveHistory()
	s.events[0].Title = "edited"
	s.events = append(s.events, Event{ID: "b", State: "Activity", Time: stamp(0), Title: "second"})
	s.saveHistory()
	// A torn last line from a crash mid-append must not lose the rest.
	f, _ := os.OpenFile(file+".journal", os.O_WRONLY|os.O_APPEND, 0600)
	f.WriteString(`{"id":"c","tit`)
	f.Close()

	restarted := &server{history: file}
	restarted.loadHistory()
	titles := map[string]string{}
	for _, e := range restarted.events {
		titles[e.ID] = e.Title
	}
	if len(restarted.events) != 2 || titles["a"] != "edited" || titles["b"] != "second" {
		t.Fatalf("journal not replayed: %+v", titles)
	}

	// The first save after a restart folds the journal into the snapshot.
	restarted.saveHistory()
	if fileSize(file+".journal") != 0 {
		t.Fatal("journal was not compacted after restart")
	}
}

func TestHistoryCompactsWhenJournalIsLarge(t *testing.T) {
	s, file := newHistoryServer(t)
	s.events = []Event{{ID: "a", State: "Activity", Time: stamp(0)}}
	s.saveHistory()
	s.historyStore.journalBytes = historyJournalLimit + 1
	s.events = append(s.events, Event{ID: "b", State: "Activity", Time: stamp(0)})
	s.saveHistory()
	if fileSize(file+".journal") != 0 || !strings.Contains(readFile(file), `"b"`) {
		t.Fatal("large journal was not compacted")
	}
}

func readFile(path string) string {
	data, _ := os.ReadFile(path)
	return string(data)
}
