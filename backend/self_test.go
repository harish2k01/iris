package main

import (
	"encoding/json"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestHourlyWritesCoverADay(t *testing.T) {
	start := time.Date(2026, 12, 22, 10, 30, 0, 0, time.UTC)
	hours := countHour(nil, start, 100)
	hours = countHour(hours, start.Add(10*time.Minute), 50)
	if len(hours) != 1 || hours[0].writes != 2 || hours[0].bytes != 150 {
		t.Fatal(hours)
	}
	hours = countHour(hours, start.Add(23*time.Hour), 1)
	if len(hours) != 2 {
		t.Fatal(hours)
	}
	if left := dropOldHours(hours, start.Add(24*time.Hour)); len(left) != 1 || left[0].bytes != 1 {
		t.Fatal(left)
	}
}

func TestSelfReportsItsOwnWrites(t *testing.T) {
	s, _ := newHistoryServer(t)
	s.token = strings.Repeat("x", 32)
	s.started = time.Now().Add(-time.Hour)
	s.events = []Event{{ID: "a", State: "Activity", Time: stamp(0)}}
	s.saveHistory()
	s.events = append(s.events, Event{ID: "b", State: "Activity", Time: stamp(0)})
	s.saveHistory()
	s.saveHistory() // nothing new, so nothing written
	call := func(token string) *httptest.ResponseRecorder {
		r := httptest.NewRequest("GET", "/v1/self", nil)
		r.Header.Set("Authorization", "Bearer "+token)
		w := httptest.NewRecorder()
		s.selfEndpoint(w, r)
		return w
	}
	if w := call("wrong"); w.Code != 401 {
		t.Fatal(w.Code)
	}
	var report SelfReport
	if w := call(s.token); w.Code != 200 || json.Unmarshal(w.Body.Bytes(), &report) != nil {
		t.Fatal(w.Code)
	}
	h := report.History
	if report.Version != "dev" || h.Records != 2 || h.Writes != 2 || int64(h.Written) != h.DiskBytes || h.LastSave == "" || !h.Persistent {
		t.Fatalf("%+v", report)
	}
	if h.Since != s.started.UTC().Format(time.RFC3339) {
		t.Fatal("a young backend must not claim a full day:", h.Since)
	}
}
