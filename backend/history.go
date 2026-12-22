package main

import (
	"bufio"
	"bytes"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"log/slog"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync/atomic"
	"time"
)

// History is stored as a compacted snapshot (HISTORY_FILE) plus an append-only
// journal next to it (HISTORY_FILE + ".journal"). A save appends only the
// records that changed, so its cost follows what happened, not how much history
// is kept. The snapshot is rewritten when the journal grows or ages.
//
// Every collection (about every 15 s) refreshes fields such as LastSeen on
// active incidents and the timestamp of repeating Kubernetes warnings. Those
// volatile changes are appended at most once per historyVolatileInterval;
// new records and state changes are appended immediately.
var (
	historyVolatileInterval = 30 * time.Minute
	historyCompactInterval  = 6 * time.Hour
	historyJournalLimit     = int64(2 << 20)
	historySummaryInterval  = time.Hour
)

type historyRecordHash struct {
	full, stable [sha256.Size]byte
}

type historyStore struct {
	persisted       map[string]historyRecordHash // what the snapshot plus journal hold
	journalBytes    int64
	compacted       time.Time
	volatileFlushed time.Time
	summaryAt       time.Time

	bytesWritten atomic.Uint64 // since start
	writes       atomic.Uint64
	hourBytes    uint64
	hourWrites   uint64
	hours        []hourlyWrites // the last day, for Settings
	lastSave     time.Time
}

func (s *server) historyJournal() string { return s.history + ".journal" }

// volatileFree blanks the fields that change on every collection while nothing
// meaningful happens.
func volatileFree(e Event) Event {
	e.LastSeen = ""
	e.ThrottledPeriodsPercent = nil
	e.Detail = ""
	if e.State == "Observed" {
		e.Time = ""
	}
	return e
}

func hashEvent(e Event) historyRecordHash {
	full, _ := json.Marshal(e)
	stable, _ := json.Marshal(volatileFree(e))
	return historyRecordHash{full: sha256.Sum256(full), stable: sha256.Sum256(stable)}
}

func (s *server) loadHistory() {
	if s.history == "" {
		return
	}
	data, err := os.ReadFile(s.history)
	if err != nil && !os.IsNotExist(err) {
		slog.Error("history_load_failed")
		return
	}
	if len(data) > 0 && json.Unmarshal(data, &s.events) != nil {
		slog.Error("history_decode_failed")
		s.events = []Event{}
	}
	replayed, skipped := s.replayJournal()
	for i := range s.events {
		e := &s.events[i]
		if e.State == "" {
			e.State = "Activity"
			if e.Source == "Kubernetes" {
				e.State = "Observed"
			}
			if e.Source == "Prometheus" && strings.HasPrefix(e.ID, "{") {
				e.ID = "alert:" + e.ID
				e.Domain = "Prometheus"
				e.State = "Unknown"
				e.Evidence = "Legacy alert; awaiting a fresh observation"
			}
		}
	}
	slog.Info("history_loaded", "records", len(s.events), "journal_records", replayed, "journal_skipped", skipped)
}

// replayJournal upserts each journal record by ID. A torn last line (the pod
// stopped mid-write) is skipped.
func (s *server) replayJournal() (replayed, skipped int) {
	file, err := os.Open(s.historyJournal())
	if err != nil {
		return 0, 0
	}
	defer file.Close()
	index := map[string]int{}
	for i, e := range s.events {
		index[e.ID] = i
	}
	scanner := bufio.NewScanner(file)
	scanner.Buffer(make([]byte, 64<<10), 4<<20)
	for scanner.Scan() {
		var e Event
		if json.Unmarshal(scanner.Bytes(), &e) != nil || e.ID == "" {
			skipped++
			continue
		}
		if i, ok := index[e.ID]; ok {
			s.events[i] = e
		} else {
			index[e.ID] = len(s.events)
			s.events = append(s.events, e)
		}
		replayed++
	}
	return replayed, skipped
}

// retainHistory orders active incidents first, then newest, and applies the
// retention limits. The caller holds s.mu.
func (s *server) retainHistory(now time.Time) {
	cutoff := now.Add(-historyRetentionDays * 24 * time.Hour)
	sort.SliceStable(s.events, func(i, j int) bool {
		ai := s.events[i].Domain != "" && s.events[i].State != "Resolved"
		aj := s.events[j].Domain != "" && s.events[j].State != "Resolved"
		if ai != aj {
			return ai
		}
		return eventOrder(s.events[i]) > eventOrder(s.events[j])
	})
	kept := s.events[:0]
	for _, event := range s.events {
		stampValue := event.Time
		if event.ResolvedAt != "" {
			stampValue = event.ResolvedAt
		}
		stamp, _ := time.Parse(time.RFC3339, stampValue)
		if (stamp.After(cutoff) || event.State == "Firing" || event.State == "Unknown" || event.State == "Pending") && len(kept) < historyRecordLimit && !(event.Source == "Test" && strings.HasPrefix(event.Title, "Olympus verification ")) {
			kept = append(kept, event)
		}
	}
	s.events = kept
}

func (s *server) saveHistory() error {
	if s.history == "" {
		return nil
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	now := time.Now()
	s.retainHistory(now)
	h := &s.historyStore
	defer s.summarizeHistoryWrites(now)

	if h.persisted == nil || h.journalBytes > historyJournalLimit || (h.journalBytes > 0 && now.Sub(h.compacted) > historyCompactInterval) {
		return s.compactHistory(now)
	}

	flushVolatile := now.Sub(h.volatileFlushed) >= historyVolatileInterval
	var lines bytes.Buffer
	changed := map[string]historyRecordHash{}
	for _, e := range s.events {
		hash := hashEvent(e)
		prev, known := h.persisted[e.ID]
		if known && prev.full == hash.full {
			continue
		}
		if known && prev.stable == hash.stable && !flushVolatile {
			continue
		}
		line, _ := json.Marshal(e)
		lines.Write(line)
		lines.WriteByte('\n')
		changed[e.ID] = hash
	}
	if flushVolatile {
		h.volatileFlushed = now
	}
	if lines.Len() == 0 {
		return nil
	}
	file, err := os.OpenFile(s.historyJournal(), os.O_WRONLY|os.O_CREATE|os.O_APPEND, 0600)
	if err == nil {
		_, err = file.Write(lines.Bytes())
		if closeErr := file.Close(); err == nil {
			err = closeErr
		}
	}
	if err != nil {
		slog.Error("history_save_failed", "stage", "journal")
		return fmt.Errorf("history storage unavailable")
	}
	for id, hash := range changed {
		h.persisted[id] = hash
	}
	h.journalBytes += int64(lines.Len())
	h.recordWrite(lines.Len())
	return nil
}

// compactHistory writes the snapshot atomically and starts an empty journal.
// The caller holds s.mu.
func (s *server) compactHistory(now time.Time) error {
	h := &s.historyStore
	data, _ := json.Marshal(s.events)
	tmp := s.history + ".tmp"
	if os.MkdirAll(filepath.Dir(s.history), 0700) != nil || os.WriteFile(tmp, data, 0600) != nil || os.Rename(tmp, s.history) != nil {
		slog.Error("history_save_failed", "stage", "snapshot")
		return fmt.Errorf("history storage unavailable")
	}
	if err := os.Remove(s.historyJournal()); err != nil && !os.IsNotExist(err) {
		slog.Error("history_save_failed", "stage", "journal_reset")
		return fmt.Errorf("history storage unavailable")
	}
	h.persisted = make(map[string]historyRecordHash, len(s.events))
	for _, e := range s.events {
		h.persisted[e.ID] = hashEvent(e)
	}
	h.journalBytes = 0
	h.compacted = now
	h.volatileFlushed = now
	h.recordWrite(len(data))
	slog.Info("history_compacted", "records", len(s.events), "bytes", len(data))
	return nil
}

func (h *historyStore) recordWrite(n int) {
	h.bytesWritten.Add(uint64(n))
	h.writes.Add(1)
	h.hourBytes += uint64(n)
	h.hourWrites++
	h.lastSave = time.Now()
	h.hours = countHour(h.hours, h.lastSave, n)
}

// summarizeHistoryWrites logs the write volume once an hour, so a regression
// shows in `kubectl logs` without extra tooling. The caller holds s.mu.
func (s *server) summarizeHistoryWrites(now time.Time) {
	h := &s.historyStore
	if h.summaryAt.IsZero() {
		h.summaryAt = now
		return
	}
	if now.Sub(h.summaryAt) < historySummaryInterval {
		return
	}
	slog.Info("history_write_summary", "window_minutes", int(now.Sub(h.summaryAt).Minutes()), "writes", h.hourWrites, "bytes", h.hourBytes, "journal_bytes", h.journalBytes, "records", len(s.events))
	h.summaryAt, h.hourBytes, h.hourWrites = now, 0, 0
}
