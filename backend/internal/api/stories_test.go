package api

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/go-chi/chi/v5"
)

func TestWhatsNew120PublicationWindow(t *testing.T) {
	published := time.Date(2026, 12, 22, 10, 0, 0, 0, time.FixedZone("MSK", 3*3600))
	schedule := StorySchedule{Enabled: true, PublishedAt: published.Format(time.RFC3339)}
	for _, tt := range []struct {
		name        string
		offset      time.Duration
		version     string
		wantVisible bool
	}{
		{"before publication", -time.Second, "1.2.0", false},
		{"at publication", 0, "1.2.0", true},
		{"android 9 build", time.Hour, "1.2.0-a9", true},
		{"old version", 0, "1.1.3", false},
		{"later version", 0, "1.2.1", false},
		{"before expiry", whatsNewWindow - time.Second, "1.2.0", true},
		{"at expiry", whatsNewWindow, "1.2.0", false},
	} {
		t.Run(tt.name, func(t *testing.T) {
			cover := availableWhatsNew120(published.Add(tt.offset), tt.version, schedule)
			if (cover != nil) != tt.wantVisible {
				t.Fatalf("visibility = %v, want %v", cover != nil, tt.wantVisible)
			}
			if cover != nil && (cover.ID != whatsNew120ID || cover.ValidForMS != (whatsNewWindow-tt.offset).Milliseconds()) {
				t.Fatalf("wrong story confirmation: %+v", cover)
			}
		})
	}
	if availableWhatsNew120(published, "1.2.0", StorySchedule{PublishedAt: schedule.PublishedAt}) != nil ||
		availableWhatsNew120(published, "1.2.0", StorySchedule{Enabled: true, PublishedAt: "invalid"}) != nil {
		t.Fatal("disabled and invalid schedules must remain hidden")
	}
}

func TestStoryEndpointsConfirmReleaseAndCards(t *testing.T) {
	previous := cachedConfig
	cachedConfig = &configCache{
		loaded: time.Now(),
		cfg: AppConfig{Stories: map[string]StorySchedule{
			whatsNew120ID: {Enabled: true, PublishedAt: time.Now().Add(-time.Hour).Format(time.RFC3339)},
		}},
	}
	t.Cleanup(func() { cachedConfig = previous })
	routes := chi.NewRouter()
	h := &Handler{}
	routes.Get("/stories", h.ListStories)
	routes.Get("/stories/{id}", h.GetStory)
	get := func(path string) *httptest.ResponseRecorder {
		t.Helper()
		out := httptest.NewRecorder()
		routes.ServeHTTP(out, httptest.NewRequest(http.MethodGet, path, nil))
		if out.Header().Get("Cache-Control") != "no-store" {
			t.Fatal("story availability must not be cached by a shared proxy")
		}
		return out
	}
	var list struct{ Stories []storyCover }
	out := get("/stories?version=1.2.0")
	if err := json.Unmarshal(out.Body.Bytes(), &list); out.Code != http.StatusOK || err != nil || len(list.Stories) != 1 {
		t.Fatalf("story catalogue = %d, %s", out.Code, out.Body)
	}
	detailURL := "/stories/" + list.Stories[0].ID
	out = get(detailURL + "?version=1.2.0")
	var detail struct {
		storyCover
		Cards []storyCard
	}
	if err := json.Unmarshal(out.Body.Bytes(), &detail); out.Code != http.StatusOK || err != nil ||
		detail.ID != whatsNew120ID || detail.ValidForMS <= 0 || len(detail.Cards) != 4 {
		t.Fatalf("story detail = %d, %s", out.Code, out.Body)
	}
	if out := get(detailURL + "?version=1.1.3"); out.Code != http.StatusNotFound {
		t.Fatalf("an older client can open a newer story: %d", out.Code)
	}
	cachedConfig.cfg.Stories[whatsNew120ID] = StorySchedule{Enabled: false}
	if out := get(detailURL + "?version=1.2.0"); out.Code != http.StatusNotFound {
		t.Fatalf("previously listed story can open after disable: %d", out.Code)
	}
}
