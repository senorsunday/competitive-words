package main

import (
	"bytes"
	"context"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"net/url"
	"os"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"
)

// Turn alerts for Cloud Games (docs/adr/0006-turn-alerts-through-the-fly-server.md).
//
// After a player's turn is saved in Firestore, their app posts the room's ID here with its Firebase ID
// token. The room is read with that token, so firestore.rules decides whether the caller may see it. The
// player who is up next is then looked up in the room itself, never taken from the request, and their
// registered phones get a push that carries only the room's ID. Nothing is written to disk.

const (
	envServiceAccount    = "FIREBASE_SERVICE_ACCOUNT" // Service account key: the JSON file's text, or that text in base64
	envFirestoreDatabase = "FIRESTORE_DATABASE_ID"

	maxIDTokenLength     = 4096
	maxAlertDevices      = 10
	maxConcurrentAlerts  = 16
	maxAlertedTurns      = 20_000
	alertedTurnRetention = time.Hour
	alertRequestTimeout  = 10 * time.Second
	alertPushTTL         = "3600s" // After an hour the app's own check has long caught up
	maxGoogleResponse    = 256 * 1024
	googleScopes         = "https://www.googleapis.com/auth/firebase.messaging https://www.googleapis.com/auth/datastore"
)

var firestoreIDPattern = regexp.MustCompile(`^[A-Za-z0-9_-]{1,128}$`)

type turnAlerter struct {
	projectID   string
	databaseID  string
	clientEmail string
	privateKey  *rsa.PrivateKey

	firestoreBase string
	fcmBase       string
	tokenURL      string
	client        *http.Client
	nowFunc       func() time.Time

	ipLimiter        *ipRateLimiter // By client IP, before anything is sent to Google
	recipientLimiter *ipRateLimiter // By the player who would be alerted
	slots            chan struct{}

	mu          sync.Mutex
	alerted     map[string]time.Time // Turns that were already sent, so repeats of a request do nothing
	accessToken string
	tokenExpiry time.Time
	lastLog     time.Time
}

// newTurnAlerterFromEnv returns nil when no service account is configured or it can't be used. The relay
// must keep running either way, so a bad key turns off the alerts and nothing else.
func newTurnAlerterFromEnv() *turnAlerter {
	raw := strings.TrimSpace(os.Getenv(envServiceAccount))
	if raw == "" {
		log.Printf("turn alerts are off: %s is not set", envServiceAccount)
		return nil
	}
	a, err := newTurnAlerter(raw, strings.TrimSpace(os.Getenv(envFirestoreDatabase)))
	if err != nil {
		log.Printf("turn alerts are off: %s can't be used: %v", envServiceAccount, err)
		return nil
	}
	log.Printf("turn alerts are on for Firebase project %s", a.projectID)
	return a
}

func newTurnAlerter(serviceAccount, databaseID string) (*turnAlerter, error) {
	raw := []byte(serviceAccount)
	if !strings.HasPrefix(serviceAccount, "{") {
		decoded, err := base64.StdEncoding.DecodeString(strings.Join(strings.Fields(serviceAccount), ""))
		if err != nil {
			return nil, errors.New("it is neither JSON nor base64")
		}
		raw = decoded
	}
	var key struct {
		ProjectID   string `json:"project_id"`
		ClientEmail string `json:"client_email"`
		PrivateKey  string `json:"private_key"`
	}
	// The errors below never quote the value, because it holds a private key.
	if err := json.Unmarshal(raw, &key); err != nil {
		return nil, errors.New("it is not valid JSON")
	}
	if key.ProjectID == "" || key.ClientEmail == "" || key.PrivateKey == "" {
		return nil, errors.New("project_id, client_email or private_key is missing")
	}
	block, _ := pem.Decode([]byte(key.PrivateKey))
	if block == nil {
		return nil, errors.New("private_key is not PEM")
	}
	parsed, err := x509.ParsePKCS8PrivateKey(block.Bytes)
	if err != nil {
		return nil, errors.New("private_key can't be parsed")
	}
	rsaKey, ok := parsed.(*rsa.PrivateKey)
	if !ok {
		return nil, errors.New("private_key is not an RSA key")
	}
	if databaseID == "" {
		databaseID = "(default)"
	}
	return &turnAlerter{
		projectID:     key.ProjectID,
		databaseID:    databaseID,
		clientEmail:   key.ClientEmail,
		privateKey:    rsaKey,
		firestoreBase: "https://firestore.googleapis.com",
		fcmBase:       "https://fcm.googleapis.com",
		tokenURL:      "https://oauth2.googleapis.com/token",
		client: &http.Client{
			Timeout: alertRequestTimeout,
			// A redirect would carry a caller's token somewhere else.
			CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
		},
		nowFunc:          time.Now,
		ipLimiter:        newIPRateLimiter(1.0, 30.0),
		recipientLimiter: newIPRateLimiter(0.1, 10.0),
		slots:            make(chan struct{}, maxConcurrentAlerts),
		alerted:          make(map[string]time.Time),
	}, nil
}

func (a *turnAlerter) prune() {
	now := a.nowFunc()
	a.ipLimiter.Prune(now)
	a.recipientLimiter.Prune(now)
	a.mu.Lock()
	defer a.mu.Unlock()
	a.pruneAlertedLocked(now)
}

func (a *turnAlerter) pruneAlertedLocked(now time.Time) {
	for k, at := range a.alerted {
		if now.Sub(at) > alertedTurnRetention {
			delete(a.alerted, k)
		}
	}
}

// claim reports whether this turn still needs an alert, and records it as sent.
func (a *turnAlerter) claim(turn string) bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	now := a.nowFunc()
	if at, seen := a.alerted[turn]; seen && now.Sub(at) <= alertedTurnRetention {
		return false
	}
	if len(a.alerted) >= maxAlertedTurns {
		a.pruneAlertedLocked(now)
		if len(a.alerted) >= maxAlertedTurns {
			return false
		}
	}
	a.alerted[turn] = now
	return true
}

func (a *turnAlerter) release(turn string) {
	a.mu.Lock()
	defer a.mu.Unlock()
	delete(a.alerted, turn)
}

// logProblem writes at most one line a minute, with no player, room or phone in it.
func (a *turnAlerter) logProblem(err error) {
	a.mu.Lock()
	now := a.nowFunc()
	quiet := now.Sub(a.lastLog) < time.Minute
	if !quiet {
		a.lastLog = now
	}
	a.mu.Unlock()
	if !quiet {
		log.Printf("turn alert not sent: %v", err)
	}
}

func (s *SignalingServer) handleTurnAlert(w http.ResponseWriter, r *http.Request) {
	setSecurityHeaders(w)
	if r.Method != http.MethodPost {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	a := s.turnAlerts
	if a == nil {
		// The app takes 501 as "don't ask again until the next launch".
		http.Error(w, "turn alerts are not configured", http.StatusNotImplemented)
		return
	}
	if !a.ipLimiter.Allow(s.extractClientIP(r), a.nowFunc()) {
		http.Error(w, "rate limit exceeded", http.StatusTooManyRequests)
		return
	}
	idToken, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	callerUID := idTokenSubject(idToken)
	if !ok || callerUID == "" {
		http.Error(w, "sign-in required", http.StatusUnauthorized)
		return
	}
	var body struct {
		RoomID string `json:"roomId"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil || !firestoreIDPattern.MatchString(body.RoomID) {
		http.Error(w, "invalid roomId", http.StatusBadRequest)
		return
	}
	select {
	case a.slots <- struct{}{}:
		defer func() { <-a.slots }()
	default:
		http.Error(w, "busy", http.StatusServiceUnavailable)
		return
	}
	// The alert still goes out if the player who moved closes the app before this ends.
	ctx, cancel := context.WithTimeout(context.WithoutCancel(r.Context()), alertRequestTimeout)
	defer cancel()

	room, status, err := a.readRoom(ctx, idToken, body.RoomID)
	switch {
	case err != nil:
		a.logProblem(err)
		http.Error(w, "could not read the room", http.StatusBadGateway)
		return
	case status == http.StatusUnauthorized, status == http.StatusForbidden, status == http.StatusNotFound:
		// One answer for all three, so this can't be used to find out which rooms exist.
		http.Error(w, "room not available", http.StatusForbidden)
		return
	case status != http.StatusOK:
		a.logProblem(fmt.Errorf("Firestore answered %d for the room", status))
		http.Error(w, "could not read the room", http.StatusBadGateway)
		return
	}
	if !slices.Contains(room.memberUIDs, callerUID) {
		http.Error(w, "room not available", http.StatusForbidden)
		return
	}

	// Whoever is up must be a member: any member can write activeTurnUid, and it must not be a way to
	// alert a stranger. A player is never alerted about their own move.
	next := room.activeTurnUID
	if room.status != "IN_PROGRESS" || next == callerUID ||
		!firestoreIDPattern.MatchString(next) || !slices.Contains(room.memberUIDs, next) {
		w.WriteHeader(http.StatusNoContent)
		return
	}
	turn := strings.Join([]string{body.RoomID, room.matchID, strconv.FormatInt(room.turnNumber, 10), next}, "|")
	if !a.claim(turn) {
		w.WriteHeader(http.StatusNoContent)
		return
	}
	if !a.recipientLimiter.Allow(next, a.nowFunc()) {
		a.release(turn)
		http.Error(w, "rate limit exceeded", http.StatusTooManyRequests)
		return
	}
	if err := a.alert(ctx, next, body.RoomID); err != nil {
		a.release(turn)
		a.logProblem(err)
		http.Error(w, "could not send the alert", http.StatusBadGateway)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// idTokenSubject reads the user ID from a Firebase ID token without checking its signature. The result
// counts only after Firestore has accepted the same token.
func idTokenSubject(token string) string {
	if token == "" || len(token) > maxIDTokenLength {
		return ""
	}
	parts := strings.Split(token, ".")
	if len(parts) != 3 {
		return ""
	}
	payload, err := base64.RawURLEncoding.DecodeString(parts[1])
	if err != nil {
		return ""
	}
	var claims struct {
		Subject string `json:"sub"`
	}
	if json.Unmarshal(payload, &claims) != nil || !firestoreIDPattern.MatchString(claims.Subject) {
		return ""
	}
	return claims.Subject
}

type alertRoom struct {
	status        string
	matchID       string
	activeTurnUID string
	turnNumber    int64
	memberUIDs    []string
}

func (a *turnAlerter) documentsURL() string {
	return fmt.Sprintf("%s/v1/projects/%s/databases/%s/documents",
		a.firestoreBase, url.PathEscape(a.projectID), url.PathEscape(a.databaseID))
}

// readRoom reads the room as the caller, so the security rules apply. The status is Firestore's own.
func (a *turnAlerter) readRoom(ctx context.Context, idToken, roomID string) (alertRoom, int, error) {
	query := url.Values{"mask.fieldPaths": {"status", "matchId", "activeTurnUid", "turnNumber", "memberUids"}}
	var doc struct {
		Fields struct {
			Status        struct{ StringValue string }  `json:"status"`
			MatchID       struct{ StringValue string }  `json:"matchId"`
			ActiveTurnUID struct{ StringValue string }  `json:"activeTurnUid"`
			TurnNumber    struct{ IntegerValue string } `json:"turnNumber"`
			MemberUIDs    struct {
				ArrayValue struct {
					Values []struct{ StringValue string }
				}
			} `json:"memberUids"`
		} `json:"fields"`
	}
	status, err := a.call(ctx, http.MethodGet, a.documentsURL()+"/rooms/"+roomID+"?"+query.Encode(), idToken, nil, &doc)
	if err != nil || status != http.StatusOK {
		return alertRoom{}, status, err
	}
	room := alertRoom{
		status:        doc.Fields.Status.StringValue,
		matchID:       doc.Fields.MatchID.StringValue,
		activeTurnUID: doc.Fields.ActiveTurnUID.StringValue,
	}
	room.turnNumber, _ = strconv.ParseInt(doc.Fields.TurnNumber.IntegerValue, 10, 64)
	for _, v := range doc.Fields.MemberUIDs.ArrayValue.Values {
		room.memberUIDs = append(room.memberUIDs, v.StringValue)
	}
	return room, status, nil
}

// alert pushes to every phone the player registered. It fails only when no phone could be reached and a
// retry may help: a player with no phone registered, or only uninstalled ones, is not an error.
func (a *turnAlerter) alert(ctx context.Context, uid, roomID string) error {
	token, err := a.googleToken(ctx)
	if err != nil {
		return err
	}
	devices, err := a.listDevices(ctx, token, uid)
	if err != nil {
		return err
	}
	var firstErr error
	delivered := false
	for _, installationID := range devices {
		if err := a.push(ctx, token, installationID, roomID); err != nil {
			if firstErr == nil {
				firstErr = err
			}
			continue
		}
		delivered = true
	}
	if delivered {
		return nil
	}
	return firstErr
}

func (a *turnAlerter) listDevices(ctx context.Context, token, uid string) ([]string, error) {
	query := url.Values{
		"pageSize":        {strconv.Itoa(maxAlertDevices)},
		"orderBy":         {"updatedAt desc"},
		"mask.fieldPaths": {"updatedAt"},
	}
	var page struct {
		Documents []struct {
			Name string `json:"name"`
		} `json:"documents"`
	}
	status, err := a.call(ctx, http.MethodGet, a.documentsURL()+"/users/"+uid+"/devices?"+query.Encode(), token, nil, &page)
	if err != nil {
		return nil, err
	}
	if status != http.StatusOK {
		return nil, fmt.Errorf("Firestore answered %d for the player's devices", status)
	}
	var ids []string
	for _, d := range page.Documents {
		id := d.Name[strings.LastIndex(d.Name, "/")+1:]
		if firestoreIDPattern.MatchString(id) && len(ids) < maxAlertDevices {
			ids = append(ids, id)
		}
	}
	return ids, nil
}

// push sends the room's ID and nothing about the game. The app reads the room itself before it shows anything.
func (a *turnAlerter) push(ctx context.Context, token, installationID, roomID string) error {
	message := map[string]any{
		"message": map[string]any{
			"fid":     installationID,
			"data":    map[string]string{"type": "cloud_turn", "roomId": roomID},
			"android": map[string]string{"priority": "HIGH", "ttl": alertPushTTL},
		},
	}
	sendURL := fmt.Sprintf("%s/v1/projects/%s/messages:send", a.fcmBase, url.PathEscape(a.projectID))
	status, err := a.call(ctx, http.MethodPost, sendURL, token, message, nil)
	if err != nil {
		return err
	}
	if status == http.StatusNotFound {
		return nil // UNREGISTERED: the app was uninstalled or signed out there
	}
	if status != http.StatusOK {
		return fmt.Errorf("Firebase Cloud Messaging answered %d", status)
	}
	return nil
}

// googleToken exchanges the service account's signed assertion for an access token and keeps it until
// shortly before it expires.
func (a *turnAlerter) googleToken(ctx context.Context) (string, error) {
	now := a.nowFunc()
	a.mu.Lock()
	token, expiry := a.accessToken, a.tokenExpiry
	a.mu.Unlock()
	if token != "" && now.Before(expiry) {
		return token, nil
	}
	assertion, err := a.signAssertion(now)
	if err != nil {
		return "", err
	}
	form := url.Values{
		"grant_type": {"urn:ietf:params:oauth:grant-type:jwt-bearer"},
		"assertion":  {assertion},
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, a.tokenURL, strings.NewReader(form.Encode()))
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	var granted struct {
		AccessToken string `json:"access_token"`
		ExpiresIn   int64  `json:"expires_in"`
	}
	status, err := a.do(req, &granted)
	if err != nil {
		return "", err
	}
	if status != http.StatusOK || granted.AccessToken == "" {
		return "", fmt.Errorf("Google refused the service account (status %d)", status)
	}
	a.mu.Lock()
	a.accessToken = granted.AccessToken
	a.tokenExpiry = now.Add(time.Duration(granted.ExpiresIn)*time.Second - 5*time.Minute)
	a.mu.Unlock()
	return granted.AccessToken, nil
}

func (a *turnAlerter) signAssertion(now time.Time) (string, error) {
	claims, err := json.Marshal(map[string]any{
		"iss":   a.clientEmail,
		"scope": googleScopes,
		"aud":   a.tokenURL,
		"iat":   now.Unix(),
		"exp":   now.Add(time.Hour).Unix(),
	})
	if err != nil {
		return "", err
	}
	enc := base64.RawURLEncoding
	signed := enc.EncodeToString([]byte(`{"alg":"RS256","typ":"JWT"}`)) + "." + enc.EncodeToString(claims)
	digest := sha256.Sum256([]byte(signed))
	signature, err := rsa.SignPKCS1v15(rand.Reader, a.privateKey, crypto.SHA256, digest[:])
	if err != nil {
		return "", errors.New("could not sign with the service account key")
	}
	return signed + "." + enc.EncodeToString(signature), nil
}

func (a *turnAlerter) call(ctx context.Context, method, target, bearer string, body, out any) (int, error) {
	var reader io.Reader
	if body != nil {
		encoded, err := json.Marshal(body)
		if err != nil {
			return 0, err
		}
		reader = bytes.NewReader(encoded)
	}
	req, err := http.NewRequestWithContext(ctx, method, target, reader)
	if err != nil {
		return 0, errors.New("could not build a request to Google")
	}
	req.Header.Set("Authorization", "Bearer "+bearer)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	return a.do(req, out)
}

// do returns the response's status, and decodes the body into out when the status is 200.
func (a *turnAlerter) do(req *http.Request, out any) (int, error) {
	resp, err := a.client.Do(req)
	if err != nil {
		// The error's own text holds the URL, and with it a room or player ID.
		return 0, fmt.Errorf("no answer from %s", req.URL.Host)
	}
	defer resp.Body.Close()
	limited := io.LimitReader(resp.Body, maxGoogleResponse)
	if resp.StatusCode != http.StatusOK || out == nil {
		_, _ = io.Copy(io.Discard, limited)
		return resp.StatusCode, nil
	}
	if err := json.NewDecoder(limited).Decode(out); err != nil {
		return resp.StatusCode, fmt.Errorf("unreadable answer from %s", req.URL.Host)
	}
	return resp.StatusCode, nil
}
