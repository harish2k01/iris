package main

import (
	"context"
	"log/slog"
	"math"
	"net/http"
	"os"
	"sort"
	"strings"
	"sync"
	"time"
)

// The rack feed is what the public portfolio may show about the homelab. It is
// served on its own port, so nothing else in this API is reachable from there.
// Every field is copied by hand into these types: adding data to Snapshot can
// never publish it. Never add addresses, application names, alerts or versions.
type Rack struct {
	Schema   int       `json:"schema"`
	Time     string    `json:"time"`
	State    string    `json:"state"`
	LastSync string    `json:"lastSync,omitempty"`
	Machines []Machine `json:"machines"`
}
type Machine struct {
	Name          string `json:"name"`
	Kind          string `json:"kind"` // node, host, guest or board
	Role          string `json:"role"`
	Up            bool   `json:"up"`
	Host          string `json:"host,omitempty"`
	Model         string `json:"model,omitempty"`
	Cores         int    `json:"cores,omitempty"`
	MemoryGiB     int    `json:"memoryGiB,omitempty"`
	CPUPercent    *int   `json:"cpuPercent,omitempty"`
	MemoryPercent *int   `json:"memoryPercent,omitempty"`
	UptimeDays    *int   `json:"uptimeDays,omitempty"`
	Pods          *int   `json:"pods,omitempty"`
}

// A node may describe its hardware, which Kubernetes does not know.
const rackModelAnnotation = "rack.harish2k01.xyz/model"
const rackTTL = 15 * time.Second

type rackCache struct {
	sync.Mutex
	value Rack
	at    time.Time
}

// roundTo hides exact readings, which are nobody's business and only add noise.
func roundTo(value *float64, step float64) *int {
	if value == nil {
		return nil
	}
	n := int(math.Round(*value/step) * step)
	return &n
}

func percent(used, total *float64) *float64 {
	if used == nil || total == nil || *total <= 0 {
		return nil
	}
	n := *used / *total * 100
	return &n
}

func wholeGiB(total *float64) int {
	if total == nil {
		return 0
	}
	// Firmware reserves some memory, so 15.5 GiB is a 16 GB machine.
	if *total > 4 {
		return int(math.Ceil(*total/2) * 2)
	}
	return int(math.Ceil(*total))
}

func rackNodes(snapshot Snapshot, models map[string]string, uptime map[string]*float64) []Machine {
	machines := []Machine{}
	for _, node := range snapshot.Nodes {
		machine := Machine{Name: node.Name, Kind: "node", Role: node.Role, Up: node.Ready, Cores: node.Cores, MemoryGiB: wholeGiB(node.Total), Pods: node.Pods, Model: models[node.Name], UptimeDays: roundTo(uptime[node.Name], 1)}
		if node.Ready {
			machine.CPUPercent = roundTo(node.CPU, 5)
			machine.MemoryPercent = roundTo(percent(node.Used, node.Total), 5)
		}
		machines = append(machines, machine)
	}
	return machines
}

func rackState(snapshot Snapshot, machines []Machine) string {
	nodes := 0
	for _, machine := range machines {
		if machine.Kind == "node" {
			nodes++
			if !machine.Up {
				return "degraded"
			}
		}
	}
	if nodes == 0 || snapshot.ObservedAt["Nodes"] == "" {
		return "unknown"
	}
	return "healthy"
}

func lastSync(snapshot Snapshot) string {
	latest := ""
	for _, app := range snapshot.Apps {
		if app.LastSync > latest {
			latest = app.LastSync
		}
	}
	return latest
}

func (s *server) first(ctx context.Context, q, label string) map[string]*float64 {
	out := map[string]*float64{}
	rows, err := s.query(ctx, q)
	if err != nil {
		return out
	}
	for _, row := range rows {
		out[row.Metric[label]] = number(row)
	}
	return out
}

func (s *server) rack(ctx context.Context) Rack {
	s.rackFeed.Lock()
	defer s.rackFeed.Unlock()
	if time.Since(s.rackFeed.at) < rackTTL {
		return s.rackFeed.value
	}
	snapshot := s.recentSnapshot(ctx)
	models, addresses := s.rackNodeDetails(ctx)
	uptime := map[string]*float64{}
	for instance, days := range s.first(ctx, `(time() - node_boot_time_seconds{job="node-exporter"}) / 86400`, "instance") {
		if name := addresses[strings.Split(instance, ":")[0]]; name != "" {
			uptime[name] = days
		}
	}
	machines := rackNodes(snapshot, models, uptime)
	machines = append(machines, s.rackProxmox(ctx, machines)...)
	if board, ok := s.rackBoard(ctx); ok {
		machines = append(machines, board)
	}
	rack := Rack{Schema: 1, Time: snapshot.Time, State: rackState(snapshot, machines), LastSync: lastSync(snapshot), Machines: machines}
	s.rackFeed.value, s.rackFeed.at = rack, time.Now()
	return rack
}

// recentSnapshot prefers what the app's own collection already gathered, so
// portfolio visitors do not make the backend collect more often.
func (s *server) recentSnapshot(ctx context.Context) Snapshot {
	s.collect.Lock()
	snapshot, at := s.cached, s.cacheTime
	s.collect.Unlock()
	if time.Since(at) < time.Minute {
		return snapshot
	}
	return s.snapshot(ctx)
}

func (s *server) rackNodeDetails(ctx context.Context) (models, addresses map[string]string) {
	models, addresses = map[string]string{}, map[string]string{}
	var nodes struct {
		Items []struct {
			Metadata struct {
				Name        string            `json:"name"`
				Annotations map[string]string `json:"annotations"`
			} `json:"metadata"`
			Status struct {
				Addresses []struct{ Type, Address string } `json:"addresses"`
			} `json:"status"`
		} `json:"items"`
	}
	if s.get(ctx, s.kube, s.kubeURL+"/api/v1/nodes", &nodes, true) != nil {
		return
	}
	for _, node := range nodes.Items {
		models[node.Metadata.Name] = node.Metadata.Annotations[rackModelAnnotation]
		for _, address := range node.Status.Addresses {
			if address.Type == "InternalIP" {
				addresses[address.Address] = node.Metadata.Name
			}
		}
	}
	return
}

// rackGuests are the only non-Kubernetes guests that may be shown.
func rackGuests() []string {
	return strings.Split(strings.ToLower(env("RACK_GUESTS", "truenas,jellyfin")), ",")
}

// rackProxmox returns Proxmox hosts and allowed guests, and marks which nodes
// are virtual machines by matching the guest name to the node name.
func (s *server) rackProxmox(ctx context.Context, nodes []Machine) []Machine {
	up := s.first(ctx, `pve_up`, "id")
	if len(up) == 0 {
		return nil
	}
	cpu := s.first(ctx, `pve_cpu_usage_ratio * 100`, "id")
	memory := s.first(ctx, `pve_memory_usage_bytes / pve_memory_size_bytes * 100`, "id")
	size := s.first(ctx, `pve_memory_size_bytes / 1073741824`, "id")
	cores := s.first(ctx, `pve_cpu_usage_limit`, "id")
	uptime := s.first(ctx, `pve_uptime_seconds / 86400`, "id")
	guests, _ := s.query(ctx, `pve_guest_info`)
	return proxmoxMachines(nodes, guests, up, cpu, memory, size, cores, uptime)
}

func proxmoxMachines(nodes []Machine, guests []vector, up, cpu, memory, size, cores, uptime map[string]*float64) []Machine {
	describe := func(id string) Machine {
		m := Machine{Up: up[id] != nil && *up[id] == 1, MemoryGiB: wholeGiB(size[id])}
		if cores[id] != nil {
			m.Cores = int(*cores[id])
		}
		if m.Up {
			m.CPUPercent, m.MemoryPercent, m.UptimeDays = roundTo(cpu[id], 5), roundTo(memory[id], 5), roundTo(uptime[id], 1)
		}
		return m
	}
	out := []Machine{}
	for id := range up {
		if name, ok := strings.CutPrefix(id, "node/"); ok {
			host := describe(id)
			host.Name, host.Kind, host.Role = name, "host", "Virtual machine host"
			out = append(out, host)
		}
	}
	for _, row := range guests {
		name := strings.ToLower(row.Metric["name"])
		for i := range nodes {
			if strings.Contains(name, strings.ToLower(nodes[i].Name)) {
				nodes[i].Host = row.Metric["node"]
			}
		}
		for _, allowed := range rackGuests() {
			if allowed = strings.TrimSpace(allowed); allowed != "" && strings.Contains(name, allowed) {
				guest := describe(row.Metric["id"])
				// Publish the configured name, not whatever the guest is called.
				// Proxmox counts a guest's file cache as used memory, so that reading misleads.
				guest.MemoryPercent = nil
				guest.Name, guest.Kind, guest.Role, guest.Host = allowed, "guest", "Guest", row.Metric["node"]
				out = append(out, guest)
				break
			}
		}
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Kind+out[i].Name < out[j].Kind+out[j].Name })
	return out
}

func (s *server) rackBoard(ctx context.Context) (Machine, bool) {
	const where = `{host_type="raspberry-pi"}`
	up := s.scalar(ctx, `max(up`+where+`)`)
	if up == nil {
		return Machine{}, false
	}
	board := Machine{Name: "rpi3", Kind: "board", Role: "Backup DNS", Up: *up == 1}
	if board.Up {
		board.Cores = 0
		if n := s.scalar(ctx, `count(node_cpu_seconds_total{host_type="raspberry-pi",mode="idle"})`); n != nil {
			board.Cores = int(*n)
		}
		board.MemoryGiB = wholeGiB(s.scalar(ctx, `node_memory_MemTotal_bytes`+where+` / 1073741824`))
		board.CPUPercent = roundTo(s.scalar(ctx, `100 * (1 - avg(rate(node_cpu_seconds_total{host_type="raspberry-pi",mode="idle"}[5m])))`), 5)
		board.MemoryPercent = roundTo(s.scalar(ctx, `100 * (1 - node_memory_MemAvailable_bytes`+where+` / node_memory_MemTotal_bytes`+where+`)`), 5)
		board.UptimeDays = roundTo(s.scalar(ctx, `(time() - node_boot_time_seconds`+where+`) / 86400`), 1)
	}
	return board, true
}

func (s *server) rackHandler() http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/rack" {
			http.NotFound(w, r)
			return
		}
		if r.Method != http.MethodGet && r.Method != http.MethodHead {
			w.Header().Set("Allow", "GET, HEAD")
			w.WriteHeader(http.StatusMethodNotAllowed)
			return
		}
		// Not tied to the request: a visitor leaving must not cancel the shared collection.
		ctx, cancel := context.WithTimeout(context.WithoutCancel(r.Context()), 20*time.Second)
		defer cancel()
		w.Header().Set("Cache-Control", "no-store")
		write(w, http.StatusOK, s.rack(ctx))
	})
}

// serveRack runs only when RACK_ADDR is set, for example ":8081".
func (s *server) serveRack() {
	address := os.Getenv("RACK_ADDR")
	if address == "" {
		return
	}
	slog.Info("rack_feed_started", "address", address)
	server := &http.Server{Addr: address, Handler: s.rackHandler(), ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 10 * time.Second, WriteTimeout: 30 * time.Second, IdleTimeout: 60 * time.Second}
	if err := server.ListenAndServe(); err != nil {
		slog.Error("rack_feed_stopped", "failure", "listen_or_serve_failed")
	}
}
