package main

import (
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"
)

// fakeGoogle stands in for Firestore, Cloud Messaging and Google's token endpoint. Firestore accepts only
// the ID tokens in idTokens for the room and only the granted access token for the players' devices.
type fakeGoogle struct {
	t   *testing.T
	key *rsa.PrivateKey

	mu            sync.Mutex
	idTokens      map[string]bool
	room          map[string]any
	devices       map[string][]string
	fcmStatus     map[string]int
	tokenRequests int
	roomReads     int
	pushes        []map[string]any
}

func fakeIDToken(uid string) string {
	enc := base64.RawURLEncoding.EncodeToString
	return enc([]byte(`{"alg":"RS256"}`)) + "." + enc([]byte(`{"sub":"`+uid+`"}`)) + "." + enc([]byte("signature"))
}

func roomFields(status, matchID, activeUID string, turn int, members ...string) map[string]any {
	values := []any{}
	for _, m := range members {
		values = append(values, map[string]any{"stringValue": m})
	}
	return map[string]any{
		"status":        map[string]any{"stringValue": status},
		"matchId":       map[string]any{"stringValue": matchID},
		"activeTurnUid": map[string]any{"stringValue": activeUID},
		"turnNumber":    map[string]any{"integerValue": fmt.Sprint(turn)},
		"memberUids":    map[string]any{"arrayValue": map[string]any{"values": values}},
	}
}

func (g *fakeGoogle) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	g.mu.Lock()
	defer g.mu.Unlock()
	bearer := strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
	const docs = "/v1/projects/demo-project/databases/games-db/documents"
	switch {
	case r.URL.Path == "/token":
		g.tokenRequests++
		g.checkAssertion(r.FormValue("assertion"))
		_, _ = io.WriteString(w, `{"access_token":"service-token","expires_in":3600}`)
	case strings.HasPrefix(r.URL.Path, docs+"/rooms/"):
		g.roomReads++
		if !g.idTokens[bearer] {
			w.WriteHeader(http.StatusForbidden)
			return
		}
		_ = json.NewEncoder(w).Encode(map[string]any{"fields": g.room})
	case strings.HasPrefix(r.URL.Path, docs+"/users/") && strings.HasSuffix(r.URL.Path, "/devices"):
		if bearer != "service-token" {
			w.WriteHeader(http.StatusForbidden)
			return
		}
		uid := strings.TrimSuffix(strings.TrimPrefix(r.URL.Path, docs+"/users/"), "/devices")
		list := []any{}
		for _, id := range g.devices[uid] {
			list = append(list, map[string]any{"name": "projects/demo-project/databases/games-db/documents/users/" + uid + "/devices/" + id})
		}
		_ = json.NewEncoder(w).Encode(map[string]any{"documents": list})
	case r.URL.Path == "/v1/projects/demo-project/messages:send":
		if bearer != "service-token" {
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		var sent struct {
			Message map[string]any `json:"message"`
		}
		_ = json.NewDecoder(r.Body).Decode(&sent)
		if status := g.fcmStatus[fmt.Sprint(sent.Message["fid"])]; status != 0 {
			w.WriteHeader(status)
			return
		}
		g.pushes = append(g.pushes, sent.Message)
		_, _ = io.WriteString(w, `{"name":"projects/demo-project/messages/1"}`)
	default:
		g.t.Errorf("unexpected request to Google: %s %s", r.Method, r.URL.Path)
		w.WriteHeader(http.StatusTeapot)
	}
}

func (g *fakeGoogle) checkAssertion(assertion string) {
	parts := strings.Split(assertion, ".")
	if len(parts) != 3 {
		g.t.Errorf("assertion is not a JWT")
		return
	}
	signature, _ := base64.RawURLEncoding.DecodeString(parts[2])
	digest := sha256.Sum256([]byte(parts[0] + "." + parts[1]))
	if err := rsa.VerifyPKCS1v15(&g.key.PublicKey, crypto.SHA256, digest[:], signature); err != nil {
		g.t.Errorf("assertion signature does not verify: %v", err)
	}
	payload, _ := base64.RawURLEncoding.DecodeString(parts[1])
	var claims map[string]any
	_ = json.Unmarshal(payload, &claims)
	if claims["iss"] != "alerts@demo-project.iam.gserviceaccount.com" || claims["scope"] != googleScopes {
		g.t.Errorf("unexpected assertion claims: %v", claims)
	}
}

func (g *fakeGoogle) sent() []map[string]any {
	g.mu.Lock()
	defer g.mu.Unlock()
	return append([]map[string]any(nil), g.pushes...)
}

func (g *fakeGoogle) set(change func()) {
	g.mu.Lock()
	defer g.mu.Unlock()
	change()
}

func testServiceAccount(t *testing.T) (string, *rsa.PrivateKey) {
	t.Helper()
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	der, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		t.Fatal(err)
	}
	encoded, _ := json.Marshal(map[string]string{
		"project_id":   "demo-project",
		"client_email": "alerts@demo-project.iam.gserviceaccount.com",
		"private_key":  string(pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: der})),
	})
	return string(encoded), key
}

func newAlertTestServer(t *testing.T) (*httptest.Server, *fakeGoogle, *turnAlerter) {
	t.Helper()
	account, key := testServiceAccount(t)
	google := &fakeGoogle{
		t:        t,
		key:      key,
		idTokens: map[string]bool{fakeIDToken("alice"): true, fakeIDToken("bob"): true},
		room:     roomFields("IN_PROGRESS", "match-1", "bob", 4, "alice", "bob"),
		devices:  map[string][]string{"bob": {"bob-phone"}, "alice": {"alice-phone"}, "mallory": {"mallory-phone"}},
	}
	googleServer := httptest.NewServer(google)
	t.Cleanup(googleServer.Close)

	alerter, err := newTurnAlerter(account, "games-db")
	if err != nil {
		t.Fatal(err)
	}
	alerter.firestoreBase = googleServer.URL
	alerter.fcmBase = googleServer.URL
	alerter.tokenURL = googleServer.URL + "/token"

	server := NewSignalingServer(time.Minute)
	server.turnAlerts = alerter
	ts := httptest.NewServer(server.Handler())
	t.Cleanup(ts.Close)
	return ts, google, alerter
}

func postAlert(t *testing.T, ts *httptest.Server, idToken, body string) int {
	t.Helper()
	req, _ := http.NewRequest(http.MethodPost, ts.URL+"/turn-alert", strings.NewReader(body))
	if idToken != "" {
		req.Header.Set("Authorization", "Bearer "+idToken)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	_, _ = io.Copy(io.Discard, resp.Body)
	return resp.StatusCode
}

const roomBody = `{"roomId":"room1"}`

func TestTurnAlertReachesTheNextPlayerOncePerTurn(t *testing.T) {
	ts, google, _ := newAlertTestServer(t)
	google.set(func() { google.devices["bob"] = []string{"bob-phone", "bob-tablet"} })

	for range 3 {
		if got := postAlert(t, ts, fakeIDToken("alice"), roomBody); got != http.StatusNoContent {
			t.Fatalf("status %d", got)
		}
	}
	pushes := google.sent()
	if len(pushes) != 2 {
		t.Fatalf("want one push for each of Bob's two devices, got %d", len(pushes))
	}
	first := pushes[0]
	if first["fid"] != "bob-phone" {
		t.Errorf("pushed to %v", first["fid"])
	}
	data, _ := json.Marshal(first["data"])
	if string(data) != `{"roomId":"room1","type":"cloud_turn"}` {
		t.Errorf("the push must carry the room ID and nothing else, got %s", data)
	}
	if first["notification"] != nil {
		t.Errorf("the push must not carry text")
	}
	android, _ := first["android"].(map[string]any)
	if android["priority"] != "HIGH" {
		t.Errorf("priority %v", android["priority"])
	}

	// The next turn, and a rematch that starts at the same number, are new alerts.
	google.set(func() { google.room = roomFields("IN_PROGRESS", "match-1", "bob", 6, "alice", "bob") })
	postAlert(t, ts, fakeIDToken("alice"), roomBody)
	google.set(func() { google.room = roomFields("IN_PROGRESS", "match-2", "bob", 6, "alice", "bob") })
	postAlert(t, ts, fakeIDToken("alice"), roomBody)
	if got := len(google.sent()); got != 6 {
		t.Errorf("want 6 pushes after two more turns, got %d", got)
	}
	if google.tokenRequests != 1 {
		t.Errorf("the access token must be reused, asked %d times", google.tokenRequests)
	}
}

func TestTurnAlertSendsNothingWhenNobodyShouldHearIt(t *testing.T) {
	cases := map[string]map[string]any{
		"own turn":          roomFields("IN_PROGRESS", "m", "alice", 4, "alice", "bob"),
		"finished":          roomFields("FINISHED", "m", "bob", 4, "alice", "bob"),
		"waiting":           roomFields("WAITING", "", "bob", 0, "alice", "bob"),
		"free-for-all":      roomFields("IN_PROGRESS", "m", "", 4, "alice", "bob"),
		"someone outside":   roomFields("IN_PROGRESS", "m", "mallory", 4, "alice", "bob"),
		"a path, not an ID": roomFields("IN_PROGRESS", "m", "../users/mallory", 4, "alice", "../users/mallory"),
	}
	for name, room := range cases {
		t.Run(name, func(t *testing.T) {
			ts, google, _ := newAlertTestServer(t)
			google.set(func() { google.room = room })
			if got := postAlert(t, ts, fakeIDToken("alice"), roomBody); got != http.StatusNoContent {
				t.Errorf("status %d", got)
			}
			if got := google.sent(); len(got) != 0 {
				t.Errorf("sent %v", got)
			}
		})
	}
}

func TestTurnAlertRejectsCallersFirestoreDoesNotLetIn(t *testing.T) {
	ts, google, _ := newAlertTestServer(t)
	if got := postAlert(t, ts, fakeIDToken("mallory"), roomBody); got != http.StatusForbidden {
		t.Errorf("a token that Firestore refuses: status %d", got)
	}
	// Firestore lets any signed-in player read a WAITING room, so membership is checked here too.
	google.set(func() { google.idTokens[fakeIDToken("mallory")] = true })
	if got := postAlert(t, ts, fakeIDToken("mallory"), roomBody); got != http.StatusForbidden {
		t.Errorf("a signed-in player outside the room: status %d", got)
	}
	reads := google.roomReads
	for name, token := range map[string]string{
		"no token": "", "not a JWT": "abc", "no subject": fakeIDToken(""), "too long": strings.Repeat("a", maxIDTokenLength+1),
	} {
		if got := postAlert(t, ts, token, roomBody); got != http.StatusUnauthorized {
			t.Errorf("%s: status %d", name, got)
		}
	}
	for _, body := range []string{"", "{}", `{"roomId":"../users/bob"}`, `{"roomId":"a/b"}`, `{"roomId":"` + strings.Repeat("a", 129) + `"}`} {
		if got := postAlert(t, ts, fakeIDToken("alice"), body); got != http.StatusBadRequest {
			t.Errorf("body %q: status %d", body, got)
		}
	}
	if google.roomReads != reads {
		t.Errorf("a malformed request must not reach Firestore")
	}
	if got := google.sent(); len(got) != 0 {
		t.Errorf("sent %v", got)
	}
}

func TestTurnAlertRetriesAfterAFailureButNotForUninstalledApps(t *testing.T) {
	ts, google, _ := newAlertTestServer(t)
	google.set(func() { google.fcmStatus = map[string]int{"bob-phone": http.StatusServiceUnavailable} })
	if got := postAlert(t, ts, fakeIDToken("alice"), roomBody); got != http.StatusBadGateway {
		t.Errorf("status %d while Cloud Messaging is down", got)
	}
	google.set(func() { google.fcmStatus = nil })
	if got := postAlert(t, ts, fakeIDToken("alice"), roomBody); got != http.StatusNoContent {
		t.Errorf("status %d on the retry", got)
	}
	if got := len(google.sent()); got != 1 {
		t.Errorf("want the retry to be sent, got %d pushes", got)
	}

	google.set(func() {
		google.room = roomFields("IN_PROGRESS", "match-1", "bob", 8, "alice", "bob")
		google.fcmStatus = map[string]int{"bob-phone": http.StatusNotFound}
	})
	if got := postAlert(t, ts, fakeIDToken("alice"), roomBody); got != http.StatusNoContent {
		t.Errorf("status %d for an uninstalled app", got)
	}
}

func TestTurnAlertLimitsHowOftenAPlayerIsAlertedAndACallerAsks(t *testing.T) {
	ts, google, alerter := newAlertTestServer(t)
	now := time.Now()
	alerter.nowFunc = func() time.Time { return now }
	alerter.ipLimiter = newIPRateLimiter(0, 1000)
	limited := 0
	for turn := range 25 {
		google.set(func() { google.room = roomFields("IN_PROGRESS", "match-1", "bob", turn, "alice", "bob") })
		if postAlert(t, ts, fakeIDToken("alice"), roomBody) == http.StatusTooManyRequests {
			limited++
		}
	}
	if got := len(google.sent()); got != 10 || limited != 15 {
		t.Errorf("want 10 pushes and 15 refusals, got %d and %d", got, limited)
	}

	alerter.ipLimiter = newIPRateLimiter(0, 2)
	reads := google.roomReads
	for range 5 {
		postAlert(t, ts, fakeIDToken("alice"), roomBody)
	}
	if got := google.roomReads - reads; got != 2 {
		t.Errorf("want 2 reads before the caller is refused, got %d", got)
	}
}

func TestTurnAlertsAreOffWithoutAUsableServiceAccount(t *testing.T) {
	ts := httptest.NewServer(NewSignalingServer(time.Minute).Handler())
	defer ts.Close()
	if got := postAlert(t, ts, fakeIDToken("alice"), roomBody); got != http.StatusNotImplemented {
		t.Errorf("status %d", got)
	}
	resp, err := http.Get(ts.URL + "/healthz")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	var health map[string]any
	_ = json.NewDecoder(resp.Body).Decode(&health)
	if health["turnAlerts"] != false {
		t.Errorf("health %v", health)
	}

	for _, value := range []string{"", "not a key", `{"project_id":"p"}`, `{"project_id":"p","client_email":"e","private_key":"secret-text"}`} {
		t.Setenv(envServiceAccount, value)
		if newTurnAlerterFromEnv() != nil {
			t.Errorf("%q must leave the alerts off", value)
		}
		if value == "" {
			continue
		}
		if _, err := newTurnAlerter(value, ""); err == nil || strings.Contains(err.Error(), "secret-text") {
			t.Errorf("%q: error %v", value, err)
		}
	}

	account, _ := testServiceAccount(t)
	for _, value := range []string{account, base64.StdEncoding.EncodeToString([]byte(account))} {
		t.Setenv(envServiceAccount, value)
		a := newTurnAlerterFromEnv()
		if a == nil || a.projectID != "demo-project" || a.databaseID != "(default)" {
			t.Errorf("a valid key must turn the alerts on, got %+v", a)
		}
	}
}
