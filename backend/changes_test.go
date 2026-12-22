package main

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"
)

func TestDescribeSync(t *testing.T) {
	commit := strings.Repeat("a", 40)
	other := strings.Repeat("b", 40)
	sources := []argoSource{{RepoURL: "https://charts.example.com", Chart: "zot"}, {RepoURL: "https://github.com/me/ops", Ref: "values"}, {RepoURL: "https://github.com/me/ops"}}
	previous := argoHistory{Sources: sources, Revisions: []string{"0.2.1", commit, commit}}
	current := argoHistory{Sources: sources, Revisions: []string{"0.2.2", other, other}}
	current.InitiatedBy.Automated = true
	if detail, link := describeSync(current, &previous); detail != "chart 0.2.1 → 0.2.2 · commit bbbbbbb" || link != "https://github.com/me/ops/commit/"+other {
		t.Fatal(detail, link)
	}
	previous.Revisions[0] = "0.2.2"
	if detail, _ := describeSync(current, &previous); detail != "commit bbbbbbb" {
		t.Fatal(detail)
	}
	current.InitiatedBy.Automated, current.InitiatedBy.Username = false, "olympus"
	if detail, link := describeSync(current, &current); detail != "same version again · by olympus" || link != "" {
		t.Fatal(detail, link)
	}
	single := argoHistory{Source: argoSource{RepoURL: "https://git.internal/x"}, Revision: commit}
	single.InitiatedBy.Automated = true
	if detail, link := describeSync(single, nil); detail != "commit aaaaaaa" || link != "" {
		t.Fatal(detail, link)
	}
}

func TestDescribeImages(t *testing.T) {
	image := func(s string) []containerImage { return []containerImage{{"app", s}} }
	for _, c := range []struct{ from, to, want string }{
		{"ghcr.io/x/jellyfin:10.10.3", "ghcr.io/x/jellyfin:10.11.0", "jellyfin 10.10.3 → 10.11.0"},
		{"ghcr.io/x/api:" + strings.Repeat("a", 40), "ghcr.io/x/api:" + strings.Repeat("b", 40), "api aaaaaaa → bbbbbbb"},
		{"host:5000/a:1@sha256:abc", "host:5000/a:1@sha256:def", "a 1 rebuilt"},
		{"redis:7", "valkey:8", "redis → valkey 8"},
		{"a:1", "a:1", ""},
	} {
		if got := describeImages(image(c.to), image(c.from)); got != c.want {
			t.Errorf("%s -> %s: %q", c.from, c.to, got)
		}
	}
}

func TestSharedImagesAreNamedOnce(t *testing.T) {
	old := []containerImage{{"init", "app:1"}, {"web", "app:1"}}
	if got := describeImages([]containerImage{{"init", "app:2"}, {"web", "app:2"}}, old); got != "app 1 → 2" {
		t.Fatal(got)
	}
}

func changesServer(t *testing.T, now time.Time, podStatus int) *server {
	t.Helper()
	at := func(ago time.Duration) string { return now.Add(-ago).UTC().Format(time.RFC3339) }
	set := func(uid, name, revision, image, restarted string, ago time.Duration) string {
		return fmt.Sprintf(`{"metadata":{"uid":%q,"name":%q,"namespace":"media","creationTimestamp":%q,"annotations":{"deployment.kubernetes.io/revision":%q},"ownerReferences":[{"kind":"Deployment","name":"jellyfin"}]},"spec":{"template":{"metadata":{"annotations":{"kubectl.kubernetes.io/restartedAt":%q}},"spec":{"containers":[{"name":"app","image":%q}]}}}}`, uid, name, at(ago), revision, restarted, image)
	}
	h := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case strings.Contains(r.URL.Path, "applications"):
			fmt.Fprintf(w, `{"items":[{"metadata":{"name":"jellyfin"},"spec":{"destination":{"namespace":"media"}},"status":{"resources":[{"kind":"Deployment","namespace":"media","name":"jellyfin"}],"history":[
{"id":2,"deployedAt":%q,"revision":"2.0.0","source":{"chart":"jellyfin","repoURL":"r"},"initiatedBy":{"automated":true}},
{"id":1,"deployedAt":%q,"revision":"1.0.0","source":{"chart":"jellyfin","repoURL":"r"},"initiatedBy":{"automated":true}}]}}]}`, at(2*time.Hour), at(30*24*time.Hour))
		case strings.Contains(r.URL.Path, "replicasets"):
			fmt.Fprintf(w, `{"items":[%s,%s,%s]}`,
				set("u3", "jellyfin-3", "3", "jf:2", at(time.Hour), time.Hour),
				set("u1", "jellyfin-1", "1", "jf:1", "", 30*24*time.Hour),
				set("u2", "jellyfin-2", "2", "jf:2", "", 2*time.Hour-20*time.Second))
		default:
			w.WriteHeader(podStatus)
			fmt.Fprintf(w, `{"items":[{"metadata":{"uid":"p","name":"jellyfin-3-abcde","namespace":"media","ownerReferences":[{"kind":"ReplicaSet","name":"jellyfin-3"}]},"status":{"containerStatuses":[{"name":"app","restartCount":3,"lastState":{"terminated":{"reason":"OOMKilled","exitCode":137,"finishedAt":%q}}},{"name":"quiet","restartCount":0,"lastState":{}}]}}]}`, at(10*time.Minute))
		}
	}))
	t.Cleanup(h.Close)
	return &server{kube: h.Client(), kubeURL: h.URL, token: strings.Repeat("x", 32)}
}

func TestChangesJoinSyncsRolloutsAndRestarts(t *testing.T) {
	now := time.Now()
	report, ok := changesServer(t, now, 200).changes(context.Background())
	if !ok || report.Partial || len(report.Changes) != 3 {
		t.Fatalf("%v %+v", ok, report)
	}
	restart, manual, sync := report.Changes[0], report.Changes[1], report.Changes[2]
	if restart.Kind != "restart" || restart.App != "jellyfin" || restart.Name != "jellyfin" || restart.Detail != "app · ran out of memory · 3 restarts so far" {
		t.Fatalf("%+v", restart)
	}
	if manual.Kind != "rollout" || manual.Detail != "restarted by hand" || manual.App != "jellyfin" {
		t.Fatalf("%+v", manual)
	}
	if sync.Kind != "sync" || sync.Detail != "chart 1.0.0 → 2.0.0 · jf 1 → 2" {
		t.Fatalf("%+v", sync)
	}
}

func TestChangesEndpointFiltersByTimeAndReportsGaps(t *testing.T) {
	now := time.Now()
	s := changesServer(t, now, 500)
	call := func(query string) *httptest.ResponseRecorder {
		r := httptest.NewRequest("GET", "/v1/changes?"+query, nil)
		r.Header.Set("Authorization", "Bearer "+s.token)
		w := httptest.NewRecorder()
		s.changesEndpoint(w, r)
		return w
	}
	if w := call("since=yesterday"); w.Code != 400 {
		t.Fatal(w.Code)
	}
	since := url.QueryEscape(now.Add(-90 * time.Minute).UTC().Format(time.RFC3339))
	w := call("since=" + since)
	if body := w.Body.String(); w.Code != 200 || !strings.Contains(body, `"partial":true`) || !strings.Contains(body, "restarted by hand") || strings.Contains(body, `"sync"`) {
		t.Fatal(w.Code, body)
	}
	if body := call("until=" + since).Body.String(); !strings.Contains(body, `"sync"`) || strings.Contains(body, "restarted by hand") {
		t.Fatal(body)
	}
	r := httptest.NewRequest("GET", "/v1/changes", nil)
	denied := httptest.NewRecorder()
	s.changesEndpoint(denied, r)
	if denied.Code != 401 {
		t.Fatal(denied.Code)
	}
}
