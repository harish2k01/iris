package main

import (
	"net/http"
	"os"
	"time"
)

// version is the commit the image was built from, set by the image build.
var version = "dev"

type hourlyWrites struct {
	hour   time.Time
	writes int
	bytes  int
}

// SelfReport is this backend's own health, for the app's Settings.
type SelfReport struct {
	Version   string        `json:"version"`
	StartedAt string        `json:"startedAt"`
	History   HistoryHealth `json:"history"`
}

type HistoryHealth struct {
	Persistent bool   `json:"persistent"`
	Records    int    `json:"records"`
	DiskBytes  int64  `json:"diskBytes"`
	Writes     int    `json:"writes"` // in the last 24 hours, or since the start if that is later
	Written    int    `json:"writtenBytes"`
	Since      string `json:"since"`
	LastSave   string `json:"lastSave,omitempty"`
	Days       int    `json:"retentionDays"`
	MaxRecords int    `json:"maxRecords"`
}

// countHour adds a write to its hour and forgets hours older than a day.
func countHour(hours []hourlyWrites, now time.Time, bytes int) []hourlyWrites {
	hour := now.UTC().Truncate(time.Hour)
	if n := len(hours); n == 0 || !hours[n-1].hour.Equal(hour) {
		hours = append(hours, hourlyWrites{hour: hour})
	}
	last := &hours[len(hours)-1]
	last.writes++
	last.bytes += bytes
	return dropOldHours(hours, now)
}

func dropOldHours(hours []hourlyWrites, now time.Time) []hourlyWrites {
	oldest := now.UTC().Truncate(time.Hour).Add(-23 * time.Hour)
	for len(hours) > 0 && hours[0].hour.Before(oldest) {
		hours = hours[1:]
	}
	return hours
}

func (s *server) selfReport(now time.Time) SelfReport {
	s.mu.Lock()
	defer s.mu.Unlock()
	h := &s.historyStore
	health := HistoryHealth{Persistent: s.history != "", Records: len(s.events), Days: historyRetentionDays, MaxRecords: historyRecordLimit}
	since := now.UTC().Truncate(time.Hour).Add(-23 * time.Hour)
	if s.started.After(since) {
		since = s.started
	}
	health.Since = since.UTC().Format(time.RFC3339)
	for _, hour := range dropOldHours(h.hours, now) {
		health.Writes += hour.writes
		health.Written += hour.bytes
	}
	if !h.lastSave.IsZero() {
		health.LastSave = h.lastSave.UTC().Format(time.RFC3339)
	}
	if s.history != "" {
		for _, file := range []string{s.history, s.historyJournal()} {
			if info, err := os.Stat(file); err == nil {
				health.DiskBytes += info.Size()
			}
		}
	}
	return SelfReport{Version: version, StartedAt: s.started.UTC().Format(time.RFC3339), History: health}
}

func (s *server) selfEndpoint(w http.ResponseWriter, r *http.Request) {
	if !s.readAuthorized(r.Header.Get("Authorization")) {
		write(w, 401, map[string]string{"error": "Unauthorized"})
		return
	}
	if r.Method != http.MethodGet {
		w.Header().Set("Allow", http.MethodGet)
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	write(w, 200, s.selfReport(time.Now()))
}
