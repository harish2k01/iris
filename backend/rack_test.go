package main

import (
	"encoding/json"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func float(n float64) *float64 { return &n }

func TestRackPublishesOnlyAllowedFields(t *testing.T) {
	pods := 12
	snapshot := Snapshot{
		Time:       "2026-12-24T10:00:00Z",
		ObservedAt: map[string]string{"Nodes": "2026-12-24T10:00:00Z"},
		Nodes:      []Node{{Name: "zeus", Role: "Control plane", Ready: true, Cores: 4, CPU: float(22.7), Used: float(3), Total: float(7.6), Pods: &pods}},
		Apps:       []App{{Name: "vaultwarden-secret-app", URL: "https://private.example", LastSync: "2026-12-24T09:00:00Z"}},
		Active:     []Event{{Title: "private alert"}},
		Errors:     []string{"private error"},
		Links:      map[string]string{"grafana": "https://private.example"},
	}
	machines := rackNodes(snapshot, nil, nil)
	s := &server{}
	s.rackFeed.value = Rack{Schema: 1, Time: snapshot.Time, State: rackState(snapshot, machines), LastSync: lastSync(snapshot), Machines: machines}
	s.rackFeed.at = time.Now()
	w := httptest.NewRecorder()
	s.rackHandler().ServeHTTP(w, httptest.NewRequest("GET", "/rack", nil))
	body := w.Body.String()
	for _, secret := range []string{"private", "vaultwarden", "10.10."} {
		if strings.Contains(body, secret) {
			t.Fatalf("rack feed leaked %q: %s", secret, body)
		}
	}
	var rack Rack
	if json.Unmarshal([]byte(body), &rack) != nil || rack.State != "healthy" {
		t.Fatal(body)
	}
	if m := rack.Machines[0]; *m.CPUPercent != 25 || *m.MemoryPercent != 40 || m.MemoryGiB != 8 {
		t.Fatalf("readings are not rounded: %+v", m)
	}
}

func TestRackPortServesNothingElse(t *testing.T) {
	s := &server{token: strings.Repeat("a", 32)}
	for _, path := range []string{"/", "/v1/snapshot", "/v1/workload/logs", "/v1/actions/restart", "/hooks/x", "/rack/../v1/snapshot"} {
		r := httptest.NewRequest("GET", path, nil)
		r.Header.Set("Authorization", "Bearer "+s.token)
		w := httptest.NewRecorder()
		s.rackHandler().ServeHTTP(w, r)
		if w.Code != 404 {
			t.Fatalf("%s returned %d", path, w.Code)
		}
	}
	w := httptest.NewRecorder()
	s.rackHandler().ServeHTTP(w, httptest.NewRequest("POST", "/rack", nil))
	if w.Code != 405 {
		t.Fatal(w.Code)
	}
}

func TestProxmoxPlacesNodesAndHidesOtherGuests(t *testing.T) {
	nodes := []Machine{{Name: "apollo", Kind: "node"}, {Name: "zeus", Kind: "node"}}
	guest := func(id, name string) vector {
		return vector{Metric: map[string]string{"id": id, "name": name, "node": "pve"}}
	}
	up := map[string]*float64{"node/pve": float(1), "qemu/1": float(1), "qemu/2": float(1), "qemu/3": float(1)}
	none := map[string]*float64{}
	out := proxmoxMachines(nodes, []vector{guest("qemu/1", "talos-apollo"), guest("qemu/2", "TrueNAS-main"), guest("qemu/3", "bank-vm")}, up, none, none, none, none, none)
	if nodes[0].Host != "pve" || nodes[1].Host != "" {
		t.Fatalf("%+v", nodes)
	}
	if len(out) != 2 || out[0].Name != "truenas" || out[1].Name != "pve" {
		t.Fatalf("%+v", out)
	}
}

func TestRackStateReportsMissingNodes(t *testing.T) {
	if rackState(Snapshot{}, nil) != "unknown" {
		t.Fatal("no nodes must not look healthy")
	}
	if rackState(Snapshot{ObservedAt: map[string]string{"Nodes": "x"}}, []Machine{{Kind: "node", Up: false}}) != "degraded" {
		t.Fatal("a node that is down must show")
	}
}

func TestRackReusesTheAppsCollection(t *testing.T) {
	s := &server{cached: Snapshot{Time: "already collected"}, cacheTime: time.Now().Add(-30 * time.Second)}
	if s.recentSnapshot(t.Context()).Time != "already collected" {
		t.Fatal("a recent collection must be reused")
	}
}
