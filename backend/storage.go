package main

import (
	"context"
	"fmt"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

// Volume is one Longhorn volume. Figures that could not be read stay null.
type Volume struct {
	Name         string   `json:"name"` // claim, or the Longhorn name when no claim uses it
	Namespace    string   `json:"namespace"`
	Workload     string   `json:"workload,omitempty"`
	State        string   `json:"state"`      // attached, detached, ...
	Robustness   string   `json:"robustness"` // healthy, degraded, faulted, unknown
	Replicas     int      `json:"replicas"`
	LastBackup   string   `json:"lastBackup,omitempty"`
	SizeBytes    float64  `json:"sizeBytes"`
	UsedBytes    *float64 `json:"usedBytes"`
	UsedRatio    *float64 `json:"usedRatio"`
	Growth7d     *float64 `json:"growth7dBytes"`
	WritesPerDay *float64 `json:"writesPerDay"`
	FillsSoon    bool     `json:"fillsSoon"`
	Churn        bool     `json:"churn"`
}

type StorageReport struct {
	Time    string   `json:"time"`
	Volumes []Volume `json:"volumes"`
	Partial bool     `json:"partial"`
}

// StorageSummary is the part of storage every snapshot carries for the glance.
type StorageSummary struct {
	UsedBytes     float64 `json:"usedBytes"`
	CapacityBytes float64 `json:"capacityBytes"`
}

type storageCache struct {
	sync.Mutex
	report StorageReport
	ok     bool
	at     time.Time
}

const storageTTL = time.Minute

// Write churn: a volume that writes this much in a day wears the SSDs whatever
// its size, or rewrites itself over and over. The floor keeps tiny volumes,
// where a busy app easily passes the ratio, from being flagged.
const (
	churnBytesPerDay = 20e9
	churnRatio       = 20
	churnFloor       = 5e9
)

func writeChurn(perDay, size float64) bool {
	return perDay > churnBytesPerDay || (size > 0 && perDay > churnFloor && perDay/size > churnRatio)
}

const claimLabels = "namespace,persistentvolumeclaim"

// A week of history, so one busy day or a database compacting itself is not a forecast. Volumes younger than
// three days have too little to go on, and the ratio drops volumes that no longer exist. Shrinking a volume
// looks like losing free space, so one resized within the week waits until the week holds a single size.
var fillsSoonQuery = fmt.Sprintf(`predict_linear(kubelet_volume_stats_available_bytes[7d], 30*86400) < 0 and on(%[1]s) (kubelet_volume_stats_used_bytes / kubelet_volume_stats_capacity_bytes) <= %[2]g and on(%[1]s) kubelet_volume_stats_used_bytes offset 3d unless on(%[1]s) (max by(%[1]s) (max_over_time(kubelet_volume_stats_capacity_bytes[7d])) > min by(%[1]s) (min_over_time(kubelet_volume_stats_capacity_bytes[7d])))`, claimLabels, volumeWarningRatio)

const (
	volumeUsedQuery   = `max by(` + claimLabels + `) (kubelet_volume_stats_used_bytes)`
	volumeRatioQuery  = `max by(` + claimLabels + `) (kubelet_volume_stats_used_bytes / kubelet_volume_stats_capacity_bytes)`
	volumeGrowthQuery = volumeUsedQuery + ` - ` + `max by(` + claimLabels + `) (kubelet_volume_stats_used_bytes offset 7d)`
	// Averaged over samples rather than series: a volume that moved between nodes has several.
	volumeWritesQuery = `sum by(volume) (sum_over_time(longhorn_volume_write_throughput[24h])) / sum by(volume) (count_over_time(longhorn_volume_write_throughput[24h])) * 86400`
)

// storage returns the volume report, at most a minute old. ok is false when Longhorn itself could not be read.
func (s *server) storage(ctx context.Context) (StorageReport, bool) {
	s.volumes.Lock()
	defer s.volumes.Unlock()
	if !s.volumes.at.IsZero() && time.Since(s.volumes.at) < storageTTL {
		return s.volumes.report, s.volumes.ok
	}
	report, ok := s.readStorage(ctx)
	if ctx.Err() == nil { // a caller that gave up must not leave its half answer behind
		s.volumes.report, s.volumes.ok, s.volumes.at = report, ok, time.Now()
	}
	return report, ok
}

func (s *server) readStorage(ctx context.Context) (StorageReport, bool) {
	report := StorageReport{Time: time.Now().UTC().Format(time.RFC3339), Volumes: []Volume{}}
	var list struct {
		Items []struct {
			Metadata struct{ Name string }
			Spec     struct {
				Size             string
				NumberOfReplicas int
			}
			Status struct {
				State, Robustness, LastBackupAt string
				KubernetesStatus                struct {
					Namespace, PvcName string
					WorkloadsStatus    []struct{ PodName, WorkloadName, WorkloadType string }
				}
			}
		}
	}
	if s.get(ctx, s.kube, s.kubeURL+"/apis/longhorn.io/v1beta2/namespaces/longhorn-system/volumes", &list, true) != nil {
		return report, false
	}
	read := func(query string, key func(map[string]string) string) map[string]float64 {
		rows, err := s.query(ctx, query)
		if err != nil {
			report.Partial = true
			return nil
		}
		values := map[string]float64{}
		for _, row := range rows {
			if n := number(row); n != nil {
				values[key(row.Metric)] = *n
			}
		}
		return values
	}
	claim := func(m map[string]string) string { return m["namespace"] + "/" + m["persistentvolumeclaim"] }
	used, ratio, growth := read(volumeUsedQuery, claim), read(volumeRatioQuery, claim), read(volumeGrowthQuery, claim)
	filling := read(fillsSoonQuery, claim)
	writes := read(volumeWritesQuery, func(m map[string]string) string { return m["volume"] })
	pick := func(values map[string]float64, key string) *float64 {
		if v, ok := values[key]; ok {
			return &v
		}
		return nil
	}
	for _, item := range list.Items {
		k := item.Status.KubernetesStatus
		v := Volume{Name: k.PvcName, Namespace: k.Namespace, State: item.Status.State, Robustness: item.Status.Robustness, Replicas: item.Spec.NumberOfReplicas, LastBackup: item.Status.LastBackupAt}
		if v.Name == "" {
			v.Name = item.Metadata.Name
		}
		if len(k.WorkloadsStatus) > 0 {
			v.Workload = k.WorkloadsStatus[0].PodName
		}
		v.SizeBytes, _ = strconv.ParseFloat(item.Spec.Size, 64)
		id := k.Namespace + "/" + k.PvcName
		v.UsedBytes, v.UsedRatio, v.Growth7d = pick(used, id), pick(ratio, id), pick(growth, id)
		v.WritesPerDay = pick(writes, item.Metadata.Name)
		_, v.FillsSoon = filling[id]
		v.Churn = v.WritesPerDay != nil && writeChurn(*v.WritesPerDay, v.SizeBytes)
		report.Volumes = append(report.Volumes, v)
	}
	sort.SliceStable(report.Volumes, func(i, j int) bool {
		a, b := report.Volumes[i], report.Volumes[j]
		if x, y := volumeRank(a), volumeRank(b); x != y {
			return x < y
		}
		if x, y := value(a.WritesPerDay), value(b.WritesPerDay); x != y {
			return x > y
		}
		return a.Name < b.Name
	})
	return report, true
}

func value(n *float64) float64 {
	if n == nil {
		return -1
	}
	return *n
}

// volumeRank puts the volumes that need a look first.
func volumeRank(v Volume) int {
	switch {
	case v.Robustness == "faulted":
		return 0
	case v.Robustness == "degraded":
		return 1
	case v.Churn:
		return 2
	case value(v.UsedRatio) > volumeWarningRatio:
		return 3
	case v.FillsSoon:
		return 4
	}
	return 5
}

func gigabytes(n float64) string {
	if n >= 100e9 {
		return fmt.Sprintf("%.0f GB", n/1e9)
	}
	return strings.TrimSuffix(fmt.Sprintf("%.1f", n/1e9), ".0") + " GB"
}

func (s *server) churnChores(ctx context.Context) []Chore {
	report, ok := s.storage(ctx)
	if !ok {
		return nil
	}
	chores := []Chore{}
	for _, v := range report.Volumes {
		if v.Churn {
			chores = append(chores, Chore{ID: "volume-churn:" + v.Namespace + "/" + v.Name, Kind: "churn",
				Title: "Volume " + v.Name + " writes " + gigabytes(*v.WritesPerDay) + " a day", Detail: v.Namespace + " · heavy writes wear the SSDs; check what the app is doing"})
		}
	}
	return chores
}

func (s *server) storageSummary(ctx context.Context) *StorageSummary {
	used := s.scalar(ctx, `sum(max by(node) (longhorn_node_storage_usage_bytes))`)
	capacity := s.scalar(ctx, `sum(max by(node) (longhorn_node_storage_capacity_bytes))`)
	if used == nil || capacity == nil || *capacity <= 0 {
		return nil
	}
	return &StorageSummary{UsedBytes: *used, CapacityBytes: *capacity}
}

func (s *server) storageEndpoint(w http.ResponseWriter, r *http.Request) {
	if !s.readAuthorized(r.Header.Get("Authorization")) {
		write(w, 401, map[string]string{"error": "Unauthorized"})
		return
	}
	if r.Method != http.MethodGet {
		w.Header().Set("Allow", http.MethodGet)
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()
	report, ok := s.storage(ctx)
	if !ok {
		write(w, 502, map[string]string{"error": "Longhorn volumes unavailable"})
		return
	}
	write(w, 200, report)
}
