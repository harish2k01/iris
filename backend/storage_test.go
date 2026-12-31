package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestWriteChurnFlagsTheOldBugAndSparesBusySmallVolumes(t *testing.T) {
	const gib = 1 << 30
	for _, c := range []struct {
		name         string
		perDay, size float64
		want         bool
	}{
		{"history bug", 38e9, gib, true},
		{"small volume rewriting itself", 6e9, 0.125 * gib, true},
		{"busy tiny volume", 1.6e9, 0.125 * gib, false},
		{"prometheus", 6e9, 25 * gib, false},
		{"large but heavy", 25e9, 500 * gib, true},
		{"unknown size", 6e9, 0, false},
	} {
		if got := writeChurn(c.perDay, c.size); got != c.want {
			t.Errorf("%s: got %v", c.name, got)
		}
	}
}

func storageServer(t *testing.T, calls *int, longhornStatus int) *server {
	t.Helper()
	vector := func(rows string) string { return `{"status":"success","data":{"result":[` + rows + `]}}` }
	h := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.Contains(r.URL.Path, "longhorn.io") {
			*calls++
			w.WriteHeader(longhornStatus)
			w.Write([]byte(`{"items":[
{"metadata":{"name":"pvc-1"},"spec":{"size":"10737418240","numberOfReplicas":2},"status":{"state":"attached","robustness":"healthy","kubernetesStatus":{"namespace":"media","pvcName":"config","workloadsStatus":[{"podName":"app-0"}]}}},
{"metadata":{"name":"pvc-2"},"spec":{"size":"1073741824","numberOfReplicas":2},"status":{"state":"attached","robustness":"healthy","kubernetesStatus":{"namespace":"olympus","pvcName":"olympus-history"}}},
{"metadata":{"name":"pvc-3"},"spec":{"size":"1073741824","numberOfReplicas":2},"status":{"state":"detached","robustness":"unknown","kubernetesStatus":{"namespace":"","pvcName":""}}}]}`))
			return
		}
		q := r.URL.Query().Get("query")
		switch {
		case strings.Contains(q, "write_throughput"):
			w.Write([]byte(vector(`{"metric":{"volume":"pvc-1"},"value":[0,"310000000"]},{"metric":{"volume":"pvc-2"},"value":[0,"38000000000"]}`)))
		case strings.Contains(q, "predict_linear"):
			w.Write([]byte(vector("")))
		case strings.Contains(q, "offset"):
			w.WriteHeader(500)
		case strings.Contains(q, "capacity_bytes"):
			w.Write([]byte(vector(`{"metric":{"namespace":"media","persistentvolumeclaim":"config"},"value":[0,"0.58"]}`)))
		default:
			w.Write([]byte(vector(`{"metric":{"namespace":"media","persistentvolumeclaim":"config"},"value":[0,"6200000000"]}`)))
		}
	}))
	t.Cleanup(h.Close)
	return &server{client: h.Client(), kube: h.Client(), prom: h.URL, kubeURL: h.URL, token: strings.Repeat("x", 32)}
}

func TestStorageReportJoinsSourcesAndPutsProblemsFirst(t *testing.T) {
	calls := 0
	s := storageServer(t, &calls, 200)
	report, ok := s.storage(context.Background())
	if !ok || len(report.Volumes) != 3 {
		t.Fatal(ok, report)
	}
	first, second, last := report.Volumes[0], report.Volumes[1], report.Volumes[2]
	if first.Name != "olympus-history" || !first.Churn || first.UsedBytes != nil {
		t.Fatalf("%+v", first)
	}
	if second.Name != "config" || *second.UsedRatio != 0.58 || second.Workload != "app-0" || second.Growth7d != nil {
		t.Fatalf("%+v", second)
	}
	if last.Name != "pvc-3" || last.WritesPerDay != nil {
		t.Fatalf("%+v", last)
	}
	if !report.Partial {
		t.Fatal("a failed query must mark the report partial")
	}
	chores := s.churnChores(context.Background())
	if len(chores) != 1 || chores[0].Title != "Volume olympus-history writes 38 GB a day" {
		t.Fatal(chores)
	}
	if calls != 1 {
		t.Fatalf("report was not cached: %d reads", calls)
	}
	s.volumes.at = time.Now().Add(-2 * storageTTL)
	s.storage(context.Background())
	if calls != 2 {
		t.Fatal("stale report was not refreshed")
	}
}

func TestStorageEndpoint(t *testing.T) {
	calls := 0
	s := storageServer(t, &calls, 200)
	get := func(s *server, token string) *httptest.ResponseRecorder {
		r := httptest.NewRequest("GET", "/v1/storage", nil)
		r.Header.Set("Authorization", "Bearer "+token)
		w := httptest.NewRecorder()
		s.storageEndpoint(w, r)
		return w
	}
	if w := get(s, "wrong"); w.Code != 401 || calls != 0 {
		t.Fatal(w.Code, calls)
	}
	w := get(s, s.token)
	var report StorageReport
	if w.Code != 200 || json.Unmarshal(w.Body.Bytes(), &report) != nil || len(report.Volumes) != 3 {
		t.Fatal(w.Code, w.Body)
	}
	down := storageServer(t, &calls, 503)
	if w := get(down, down.token); w.Code != 502 {
		t.Fatal(w.Code)
	}
}

func TestForecastSkipsResizedVolumes(t *testing.T) {
	want := "unless on(namespace,persistentvolumeclaim) (max by(namespace,persistentvolumeclaim) (max_over_time(kubelet_volume_stats_capacity_bytes[7d])) > min by(namespace,persistentvolumeclaim) (min_over_time(kubelet_volume_stats_capacity_bytes[7d])))"
	if !strings.HasSuffix(fillsSoonQuery, want) {
		t.Fatal("a shrunk volume would be reported as filling up", fillsSoonQuery)
	}
}
