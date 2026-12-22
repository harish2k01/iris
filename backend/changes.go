package main

import (
	"context"
	"fmt"
	"net/http"
	"net/url"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

// Change is something that moved in the cluster: an Argo CD sync, a rollout or
// a container restart. Changes are read from what Argo CD and Kubernetes
// already keep, so nothing is stored and a restart of this backend loses nothing.
type Change struct {
	ID        string `json:"id"`
	Time      string `json:"time"`
	Kind      string `json:"kind"` // sync, rollout, restart
	App       string `json:"app,omitempty"`
	Namespace string `json:"namespace"`
	Name      string `json:"name"`
	Detail    string `json:"detail"`
	Link      string `json:"link,omitempty"`
	at        time.Time
}

type ChangeReport struct {
	Time    string   `json:"time"`
	Changes []Change `json:"changes"`
	Partial bool     `json:"partial"`
}

type changeCache struct {
	sync.Mutex
	report ChangeReport
	ok     bool
	at     time.Time
}

const (
	changesTTL       = 30 * time.Second
	changesWindow    = 7 * 24 * time.Hour
	changesLimit     = 400
	rolloutAfterSync = 3 * time.Minute // a rollout this soon after a sync of the same app is part of it
)

type argoSource struct{ RepoURL, Chart, TargetRevision, Ref string }

type argoHistory struct {
	ID          int64
	DeployedAt  time.Time
	Revision    string
	Revisions   []string
	Source      argoSource
	Sources     []argoSource
	InitiatedBy struct {
		Username  string
		Automated bool
	}
}

type argoChanges struct {
	Items []struct {
		Metadata struct{ Name string }
		Spec     struct{ Destination struct{ Namespace string } }
		Status   struct {
			History   []argoHistory
			Resources []struct{ Kind, Namespace, Name string }
		}
	}
}

type ownerRef struct{ Kind, Name string }

type containerImage struct{ Name, Image string }

type replicaSets struct {
	Items []struct {
		Metadata struct {
			UID, Name, Namespace string
			CreationTimestamp    time.Time
			Annotations          map[string]string
			OwnerReferences      []ownerRef
		}
		Spec struct {
			Template struct {
				Metadata struct{ Annotations map[string]string }
				Spec     struct{ InitContainers, Containers []containerImage }
			}
		}
	}
}

type podRestarts struct {
	Items []struct {
		Metadata struct {
			UID, Name, Namespace string
			OwnerReferences      []ownerRef
		}
		Status struct {
			ContainerStatuses []struct {
				Name         string
				RestartCount int
				LastState    struct {
					Terminated *struct {
						Reason     string
						ExitCode   int
						FinishedAt time.Time
					}
				}
			}
		}
	}
}

var gitCommit = regexp.MustCompile(`^[0-9a-f]{40}$`)
var githubRepo = regexp.MustCompile(`^https://github\.com/[\w.-]+/[\w.-]+$`)

func shortRevision(revision string) string {
	if gitCommit.MatchString(revision) {
		return revision[:7]
	}
	return revision
}

// revisions pairs each source of a sync with the revision it was deployed at.
func (h argoHistory) revisions() ([]argoSource, []string) {
	if len(h.Sources) > 0 {
		return h.Sources, h.Revisions
	}
	return []argoSource{h.Source}, []string{h.Revision}
}

// describeSync says what a sync brought: a chart version, a commit, or a repeat of what was there.
func describeSync(current argoHistory, previous *argoHistory) (detail, link string) {
	before := map[string]string{}
	key := func(source argoSource) string { return source.RepoURL + "|" + source.Chart }
	if previous != nil {
		sources, revisions := previous.revisions()
		for i, source := range sources {
			if i < len(revisions) {
				before[key(source)] = revisions[i]
			}
		}
	}
	parts, seen := []string{}, map[string]bool{}
	sources, revisions := current.revisions()
	for i, source := range sources {
		if i >= len(revisions) || revisions[i] == "" || seen[key(source)] {
			continue
		}
		seen[key(source)] = true
		was, known := before[key(source)]
		if known && was == revisions[i] {
			continue
		}
		if source.Chart != "" {
			if known {
				parts = append(parts, "chart "+was+" → "+revisions[i])
			} else {
				parts = append(parts, "chart "+revisions[i])
			}
			continue
		}
		parts = append(parts, "commit "+shortRevision(revisions[i]))
		repo := strings.TrimSuffix(source.RepoURL, ".git")
		if link == "" && gitCommit.MatchString(revisions[i]) && githubRepo.MatchString(repo) {
			link = repo + "/commit/" + revisions[i]
		}
	}
	if len(parts) == 0 {
		parts = append(parts, "same version again")
	}
	if !current.InitiatedBy.Automated && current.InitiatedBy.Username != "" {
		parts = append(parts, "by "+current.InitiatedBy.Username)
	}
	return strings.Join(parts, " · "), link
}

// imageParts splits an image into its short name and a readable tag.
func imageParts(image string) (name, tag string) {
	image, digest, _ := strings.Cut(image, "@")
	name = image[strings.LastIndex(image, "/")+1:]
	name, tag, _ = strings.Cut(name, ":")
	if tag == "" && digest != "" {
		tag = strings.TrimPrefix(digest, "sha256:")
		if len(tag) > 7 {
			tag = tag[:7]
		}
	}
	return name, shortRevision(tag)
}

func describeImages(current, previous []containerImage) string {
	before := map[string]string{}
	for _, c := range previous {
		before[c.Name] = c.Image
	}
	parts, seen := []string{}, map[string]bool{}
	add := func(part string) { // containers often share an image
		if !seen[part] {
			seen[part] = true
			parts = append(parts, part)
		}
	}
	for _, c := range current {
		was, known := before[c.Name]
		if !known || was == c.Image {
			continue
		}
		oldName, oldTag := imageParts(was)
		name, tag := imageParts(c.Image)
		if oldName != name {
			add(oldName + " → " + name + " " + tag)
		} else if oldTag != tag {
			add(name + " " + oldTag + " → " + tag)
		} else {
			add(name + " " + tag + " rebuilt")
		}
	}
	return strings.Join(parts, " · ")
}

// changes returns the last week, newest first, at most changesTTL old. ok is false when nothing could be read.
func (s *server) changes(ctx context.Context) (ChangeReport, bool) {
	s.changeLog.Lock()
	defer s.changeLog.Unlock()
	if !s.changeLog.at.IsZero() && time.Since(s.changeLog.at) < changesTTL {
		return s.changeLog.report, s.changeLog.ok
	}
	report, ok := s.readChanges(ctx, time.Now())
	if ctx.Err() == nil {
		s.changeLog.report, s.changeLog.ok, s.changeLog.at = report, ok, time.Now()
	}
	return report, ok
}

func (s *server) readChanges(ctx context.Context, now time.Time) (ChangeReport, bool) {
	var apps argoChanges
	var sets replicaSets
	var pods podRestarts
	failures := make([]error, 3)
	var wait sync.WaitGroup
	for i, source := range []struct {
		path string
		into any
	}{{"/apis/argoproj.io/v1alpha1/applications", &apps}, {"/apis/apps/v1/replicasets", &sets}, {"/api/v1/pods", &pods}} {
		wait.Add(1)
		go func() {
			defer wait.Done()
			failures[i] = s.get(ctx, s.kube, s.kubeURL+source.path, source.into, true)
		}()
	}
	wait.Wait()
	report := ChangeReport{Time: now.UTC().Format(time.RFC3339), Changes: []Change{}}
	failed := 0
	for _, err := range failures {
		if err != nil {
			failed++
		}
	}
	if failed == len(failures) {
		return report, false
	}
	report.Partial = failed > 0

	cutoff := now.Add(-changesWindow)
	owner := map[string]string{} // Kind/namespace/name of a managed resource -> application
	syncs := map[string][]int{}  // application -> indexes into all
	all := []Change{}
	for _, app := range apps.Items {
		name := app.Metadata.Name
		for _, r := range app.Status.Resources {
			owner[r.Kind+"/"+r.Namespace+"/"+r.Name] = name
		}
		history := append([]argoHistory{}, app.Status.History...)
		sort.SliceStable(history, func(i, j int) bool { return history[i].DeployedAt.Before(history[j].DeployedAt) })
		for i, h := range history {
			if h.DeployedAt.Before(cutoff) {
				continue
			}
			var previous *argoHistory
			if i > 0 {
				previous = &history[i-1]
			}
			detail, link := describeSync(h, previous)
			syncs[name] = append(syncs[name], len(all))
			all = append(all, Change{ID: "sync:" + name + ":" + strconv.FormatInt(h.ID, 10), Kind: "sync", App: name, Namespace: app.Spec.Destination.Namespace, Name: name, Detail: detail, Link: link, at: h.DeployedAt})
		}
	}

	type rollout struct {
		revision, index int
	}
	deployments := map[string][]rollout{}
	setOwner := map[string]string{} // namespace/ReplicaSet -> Deployment
	for i, set := range sets.Items {
		for _, ref := range set.Metadata.OwnerReferences {
			if ref.Kind == "Deployment" {
				revision, _ := strconv.Atoi(set.Metadata.Annotations["deployment.kubernetes.io/revision"])
				key := set.Metadata.Namespace + "/" + ref.Name
				deployments[key] = append(deployments[key], rollout{revision, i})
				setOwner[set.Metadata.Namespace+"/"+set.Metadata.Name] = ref.Name
			}
		}
	}
	for key, revisions := range deployments {
		sort.Slice(revisions, func(i, j int) bool { return revisions[i].revision < revisions[j].revision })
		for i := 1; i < len(revisions); i++ { // the first one known has nothing to compare with
			set, before := sets.Items[revisions[i].index], sets.Items[revisions[i-1].index]
			at := set.Metadata.CreationTimestamp
			// A rollback reuses an old ReplicaSet, whose age says nothing about when it came back.
			if at.Before(cutoff) || at.Before(before.Metadata.CreationTimestamp) {
				continue
			}
			spec, old := set.Spec.Template, before.Spec.Template
			images := describeImages(append(spec.Spec.InitContainers, spec.Spec.Containers...), append(old.Spec.InitContainers, old.Spec.Containers...))
			const restarted = "kubectl.kubernetes.io/restartedAt"
			manual := spec.Metadata.Annotations[restarted] != "" && spec.Metadata.Annotations[restarted] != old.Metadata.Annotations[restarted]
			namespace, name, _ := strings.Cut(key, "/")
			app := owner["Deployment/"+key]
			detail := images
			if detail == "" {
				detail = "new configuration"
				if manual {
					detail = "restarted by hand"
				}
			}
			if joined := joinSync(all, syncs[app], at); app != "" && joined >= 0 && !manual {
				if images != "" && !strings.Contains(all[joined].Detail, images) {
					all[joined].Detail += " · " + images
				}
				continue
			}
			all = append(all, Change{ID: "rollout:" + set.Metadata.UID, Kind: "rollout", App: app, Namespace: namespace, Name: name, Detail: detail, at: at})
		}
	}

	for _, pod := range pods.Items {
		namespace := pod.Metadata.Namespace
		app, name := "", pod.Metadata.Name
		for _, ref := range pod.Metadata.OwnerReferences {
			kind, owned := ref.Kind, ref.Name
			if deployment, ok := setOwner[namespace+"/"+ref.Name]; ok && ref.Kind == "ReplicaSet" {
				kind, owned = "Deployment", deployment
				name = deployment
			}
			if found := owner[kind+"/"+namespace+"/"+owned]; found != "" {
				app = found
			}
		}
		for _, c := range pod.Status.ContainerStatuses {
			ended := c.LastState.Terminated
			if ended == nil || c.RestartCount == 0 || ended.FinishedAt.Before(cutoff) {
				continue
			}
			reason := ended.Reason
			switch {
			case reason == "OOMKilled":
				reason = "ran out of memory"
			case reason == "" || reason == "Error" || reason == "Completed":
				reason = fmt.Sprintf("exit code %d", ended.ExitCode)
			}
			detail := reason
			if c.Name != name {
				detail = c.Name + " · " + reason
			}
			if c.RestartCount > 1 {
				detail += fmt.Sprintf(" · %d restarts so far", c.RestartCount)
			}
			all = append(all, Change{ID: fmt.Sprintf("restart:%s:%s:%d", pod.Metadata.UID, c.Name, c.RestartCount), Kind: "restart", App: app, Namespace: namespace, Name: name, Detail: detail, at: ended.FinishedAt})
		}
	}

	sort.SliceStable(all, func(i, j int) bool {
		if !all[i].at.Equal(all[j].at) {
			return all[i].at.After(all[j].at)
		}
		return all[i].ID < all[j].ID
	})
	if len(all) > changesLimit {
		all = all[:changesLimit]
	}
	for i := range all {
		all[i].Time = all[i].at.UTC().Format(time.RFC3339)
	}
	report.Changes = all
	return report, true
}

// joinSync finds the application's sync that caused a rollout at the given time, or -1.
func joinSync(all []Change, candidates []int, at time.Time) int {
	best := -1
	for _, i := range candidates {
		// Argo CD stamps a sync when it finishes, which can be a little after its first rollout.
		if gap := at.Sub(all[i].at); gap > -rolloutAfterSync && gap < rolloutAfterSync {
			if best < 0 || gap.Abs() < at.Sub(all[best].at).Abs() {
				best = i
			}
		}
	}
	return best
}

func (s *server) changesEndpoint(w http.ResponseWriter, r *http.Request) {
	if !s.readAuthorized(r.Header.Get("Authorization")) {
		write(w, 401, map[string]string{"error": "Unauthorized"})
		return
	}
	if r.Method != http.MethodGet {
		w.Header().Set("Allow", http.MethodGet)
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	since, until, ok := changeRange(r.URL.Query())
	if !ok {
		write(w, 400, map[string]string{"error": "since and until must be RFC 3339 times"})
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()
	report, ok := s.changes(ctx)
	if !ok {
		write(w, 502, map[string]string{"error": "Changes unavailable"})
		return
	}
	kept := []Change{}
	for _, change := range report.Changes {
		if !change.at.Before(since) && (until.IsZero() || !change.at.After(until)) {
			kept = append(kept, change)
		}
	}
	report.Changes = kept
	write(w, 200, report)
}

func changeRange(query url.Values) (since, until time.Time, ok bool) {
	for key, target := range map[string]*time.Time{"since": &since, "until": &until} {
		if value := query.Get(key); value != "" {
			parsed, err := time.Parse(time.RFC3339, value)
			if err != nil {
				return since, until, false
			}
			*target = parsed
		}
	}
	return since, until, true
}
