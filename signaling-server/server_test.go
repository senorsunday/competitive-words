package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func mustSend(t *testing.T, c *wsConn, env SignalEnvelope) {
	t.Helper()
	b, err := json.Marshal(env)
	if err != nil {
		t.Fatalf("marshal error: %v", err)
	}
	if err := c.WriteText(b); err != nil {
		t.Fatalf("write error: %v", err)
	}
}

func mustRead(t *testing.T, c *wsConn) SignalEnvelope {
	t.Helper()
	raw, err := c.ReadText(MaxMessageBytes)
	if err != nil {
		t.Fatalf("read error: %v", err)
	}
	var env SignalEnvelope
	if err := json.Unmarshal(raw, &env); err != nil {
		t.Fatalf("unmarshal error: %v", err)
	}
	return env
}

func TestSignalingRoomLifecycleRelayCapacityAndTTL(t *testing.T) {
	now := time.Date(2026, 11, 23, 12, 0, 0, 0, time.UTC)
	srv := NewSignalingServer(5 * time.Minute)
	srv.nowFunc = func() time.Time { return now }

	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()
	addr := strings.TrimPrefix(ts.URL, "http://")

	// Health endpoint check
	resp, err := http.Get(ts.URL + "/healthz")
	if err != nil || resp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 /healthz, got err=%v status=%v", err, resp)
	}
	_ = resp.Body.Close()

	// Peer 1 creates a room
	c1, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial c1: %v", err)
	}
	defer c1.Close()

	mustSend(t, c1, SignalEnvelope{Type: "create_room", PeerID: "peer-1"})
	created := mustRead(t, c1)
	if created.Type != "room_created" || len(created.Room) != 6 {
		t.Fatalf("unexpected room_created: %+v", created)
	}
	if len(created.Capabilities) == 0 || created.Capabilities[0] != "relay" {
		t.Fatalf("expected relay capability in room_created, got %+v", created.Capabilities)
	}
	roomCode := created.Room

	// Peer 2 joins the room -> Peer 1 gets peer_joined, Peer 2 gets room_joined
	c2, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial c2: %v", err)
	}
	defer c2.Close()

	mustSend(t, c2, SignalEnvelope{Type: "join_room", Room: roomCode, PeerID: "peer-2"})
	joined2 := mustRead(t, c2)
	if joined2.Type != "room_joined" || len(joined2.Peers) != 2 {
		t.Fatalf("unexpected room_joined: %+v", joined2)
	}
	if len(joined2.Capabilities) == 0 || joined2.Capabilities[0] != "relay" {
		t.Fatalf("expected relay capability in room_joined, got %+v", joined2.Capabilities)
	}
	notified1 := mustRead(t, c1)
	if notified1.Type != "peer_joined" || notified1.PeerID != "peer-2" {
		t.Fatalf("expected peer_joined for peer-2, got %+v", notified1)
	}

	// Targeted E2E relay frame peer-1 -> peer-2
	mustSend(t, c1, SignalEnvelope{
		Type:    "relay",
		Target:  "peer-2",
		Payload: json.RawMessage(`{"cw_relay":true,"k":"d","b":"ciphertext"}`),
	})
	relayedAt2 := mustRead(t, c2)
	if relayedAt2.Type != "relay" || relayedAt2.PeerID != "peer-1" || string(relayedAt2.Payload) != `{"cw_relay":true,"k":"d","b":"ciphertext"}` {
		t.Fatalf("unexpected relayed frame: %+v", relayedAt2)
	}

	// Fill remaining 2 seats (peer-3, peer-4), then verify peer-5 is rejected (max 4 peers)
	c3, _ := dialWebSocket(addr, "/ws")
	defer c3.Close()
	mustSend(t, c3, SignalEnvelope{Type: "join_room", Room: roomCode, PeerID: "peer-3"})
	_ = mustRead(t, c3)
	_ = mustRead(t, c1)
	_ = mustRead(t, c2)

	c4, _ := dialWebSocket(addr, "/ws")
	defer c4.Close()
	mustSend(t, c4, SignalEnvelope{Type: "join_room", Room: roomCode, PeerID: "peer-4"})
	_ = mustRead(t, c4)
	_ = mustRead(t, c1)
	_ = mustRead(t, c2)
	_ = mustRead(t, c3)

	c5, _ := dialWebSocket(addr, "/ws")
	defer c5.Close()
	mustSend(t, c5, SignalEnvelope{Type: "join_room", Room: roomCode, PeerID: "peer-5"})
	fullErr := mustRead(t, c5)
	if fullErr.Type != "error" || !strings.Contains(fullErr.Error, "full") {
		t.Fatalf("expected room full error for 5th peer, got %+v", fullErr)
	}

	// Disconnect peer-4 -> peer-1 receives peer_left
	_ = c4.Close()
	leftMsg := mustRead(t, c1)
	if leftMsg.Type != "peer_left" || leftMsg.PeerID != "peer-4" {
		t.Fatalf("expected peer_left for peer-4, got %+v", leftMsg)
	}

	// Advance clock beyond room TTL and verify CleanupExpiredRooms evicts the room
	now = now.Add(6 * time.Minute)
	if cleaned := srv.CleanupExpiredRooms(); cleaned != 1 {
		t.Fatalf("expected 1 expired room cleaned up, got %d", cleaned)
	}
}

func TestSignalingServerValidationAndCapacity(t *testing.T) {
	srv := NewSignalingServer(5 * time.Minute)
	srv.maxRooms = 1

	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()
	addr := strings.TrimPrefix(ts.URL, "http://")

	c1, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial c1: %v", err)
	}
	defer c1.Close()

	// Reject oversized peerId
	mustSend(t, c1, SignalEnvelope{Type: "create_room", PeerID: strings.Repeat("a", MaxPeerIDLength+1)})
	oversizedErr := mustRead(t, c1)
	if oversizedErr.Type != "error" {
		t.Fatalf("expected error for oversized peerId, got %+v", oversizedErr)
	}

	// Reject invalid room code format
	mustSend(t, c1, SignalEnvelope{Type: "join_room", Room: "BAD!", PeerID: "peer-1"})
	badCodeErr := mustRead(t, c1)
	if badCodeErr.Type != "error" {
		t.Fatalf("expected error for invalid room code, got %+v", badCodeErr)
	}

	// Fill single room slot
	mustSend(t, c1, SignalEnvelope{Type: "create_room", PeerID: "peer-1"})
	created := mustRead(t, c1)
	if created.Type != "room_created" {
		t.Fatalf("expected room_created, got %+v", created)
	}

	// Second room creation fails when at maxRooms capacity
	c2, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial c2: %v", err)
	}
	defer c2.Close()

	mustSend(t, c2, SignalEnvelope{Type: "create_room", PeerID: "peer-2"})
	capErr := mustRead(t, c2)
	if capErr.Type != "error" || !strings.Contains(capErr.Error, "capacity") {
		t.Fatalf("expected capacity error, got %+v", capErr)
	}
}

func TestSignalingServerSecurityHardening(t *testing.T) {
	srv := NewSignalingServer(5 * time.Minute)
	srv.maxConnsPerIP = 2

	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()
	addr := strings.TrimPrefix(ts.URL, "http://")

	// 1. Security headers on /healthz
	resp, err := http.Get(ts.URL + "/healthz")
	if err != nil {
		t.Fatalf("healthz request failed: %v", err)
	}
	if resp.Header.Get("X-Content-Type-Options") != "nosniff" || resp.Header.Get("X-Frame-Options") != "DENY" {
		t.Fatalf("missing security headers on /healthz: %+v", resp.Header)
	}
	_ = resp.Body.Close()

	// 2. Reject browser CSWSH upgrade with Origin header
	req, _ := http.NewRequest(http.MethodGet, ts.URL+"/ws", nil)
	req.Header.Set("Upgrade", "websocket")
	req.Header.Set("Connection", "Upgrade")
	req.Header.Set("Sec-WebSocket-Key", "dGhlIHNhbXBsZSBub25jZQ==")
	req.Header.Set("Sec-WebSocket-Version", "13")
	req.Header.Set("Origin", "https://evil.example.com")
	originResp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatalf("origin check request failed: %v", err)
	}
	if originResp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 for Origin header, got %d", originResp.StatusCode)
	}
	_ = originResp.Body.Close()

	// 2b. Allow official GitHub Pages Wasm client and localhost dev origins
	if !isAllowedBrowserOrigin("https://senorsunday.github.io") {
		t.Fatalf("expected https://senorsunday.github.io to be allowed")
	}
	if !isAllowedBrowserOrigin("http://localhost:8080") {
		t.Fatalf("expected http://localhost:8080 to be allowed")
	}
	if isAllowedBrowserOrigin("https://evil.example.com") {
		t.Fatalf("expected https://evil.example.com to be rejected")
	}

	// 3. Reject control runes in peerId and active peerId hijacking
	c1, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial c1: %v", err)
	}
	defer c1.Close()

	mustSend(t, c1, SignalEnvelope{Type: "create_room", PeerID: "bad\npeer"})
	ctrlErr := mustRead(t, c1)
	if ctrlErr.Type != "error" {
		t.Fatalf("expected error for control rune in peerId, got %+v", ctrlErr)
	}

	mustSend(t, c1, SignalEnvelope{Type: "create_room", PeerID: "alice"})
	created := mustRead(t, c1)
	if created.Type != "room_created" {
		t.Fatalf("expected room_created, got %+v", created)
	}

	c2, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial c2: %v", err)
	}
	defer c2.Close()

	mustSend(t, c2, SignalEnvelope{Type: "join_room", Room: created.Room, PeerID: "alice"})
	hijackErr := mustRead(t, c2)
	if hijackErr.Type != "error" || !strings.Contains(hijackErr.Error, "already active") {
		t.Fatalf("expected peerId hijack rejection, got %+v", hijackErr)
	}

	// 4. Third concurrent connection from same IP exceeds maxConnsPerIP=2 -> 429
	if _, err := dialWebSocket(addr, "/ws"); err == nil {
		t.Fatalf("expected 3rd connection from same IP to be rejected by maxConnsPerIP")
	} else if !strings.Contains(err.Error(), "429") {
		t.Fatalf("expected HTTP 429 for the 3rd connection, got %v", err)
	}
}

func TestSignalingServerProxyTrustAndFragmentedFrames(t *testing.T) {
	srv := NewSignalingServer(5 * time.Minute)
	srv.trustFlyIP = false
	srv.trustXFF = false

	// Spoofed Fly-Client-IP must be ignored when trustFlyIP is false
	req, _ := http.NewRequest(http.MethodGet, "http://example.local/ws", nil)
	req.RemoteAddr = "203.0.113.10:54321"
	req.Header.Set("Fly-Client-IP", "198.51.100.99")
	if got := srv.extractClientIP(req); got != "203.0.113.10" {
		t.Fatalf("expected RemoteAddr IP when trustFlyIP=false, got %q", got)
	}

	// Trusted Fly-Client-IP is respected only when explicitly enabled
	srv.trustFlyIP = true
	if got := srv.extractClientIP(req); got != "198.51.100.99" {
		t.Fatalf("expected Fly-Client-IP when trustFlyIP=true, got %q", got)
	}

	// Fragmented RFC 6455 text message (opTextFrame FIN=0 + opContinuationFrame FIN=1) is reassembled cleanly
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()
	addr := strings.TrimPrefix(ts.URL, "http://")

	c1, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial c1: %v", err)
	}
	defer c1.Close()

	writeRawFragment := func(fin bool, opcode byte, payload []byte) error {
		c1.writeMu.Lock()
		defer c1.writeMu.Unlock()
		first := opcode & 0x0F
		if fin {
			first |= 0x80
		}
		if err := c1.bw.WriteByte(first); err != nil {
			return err
		}
		if err := c1.bw.WriteByte(0x80 | byte(len(payload))); err != nil {
			return err
		}
		mask := [4]byte{0x12, 0x34, 0x56, 0x78}
		if _, err := c1.bw.Write(mask[:]); err != nil {
			return err
		}
		masked := make([]byte, len(payload))
		for i := range payload {
			masked[i] = payload[i] ^ mask[i%4]
		}
		if _, err := c1.bw.Write(masked); err != nil {
			return err
		}
		return c1.bw.Flush()
	}

	part1 := []byte(`{"type":"create_room",`)
	part2 := []byte(`"peerId":"frag-peer"}`)
	if err := writeRawFragment(false, opTextFrame, part1); err != nil {
		t.Fatalf("write frag 1: %v", err)
	}
	if err := writeRawFragment(true, opContinuationFrame, part2); err != nil {
		t.Fatalf("write frag 2: %v", err)
	}
	created := mustRead(t, c1)
	if created.Type != "room_created" || created.PeerID != "frag-peer" {
		t.Fatalf("expected room_created from fragmented message, got %+v", created)
	}
}

func TestSignalingHostTokenReclaimAndBoundedHealthBody(t *testing.T) {
	srv := NewSignalingServer(5 * time.Minute)
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()
	addr := strings.TrimPrefix(ts.URL, "http://")

	// 1. Host creates a room and receives a 64-hex-char hostToken
	hostConn, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial hostConn: %v", err)
	}
	mustSend(t, hostConn, SignalEnvelope{Type: "create_room", PeerID: "host-peer"})
	created := mustRead(t, hostConn)
	if created.Type != "room_created" || len(created.HostToken) != 64 {
		t.Fatalf("expected room_created with 64-char hostToken, got %+v", created)
	}

	// 2. Guest joins the room; room_joined must NOT expose hostToken
	guestConn, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial guestConn: %v", err)
	}
	defer guestConn.Close()
	mustSend(t, guestConn, SignalEnvelope{Type: "join_room", Room: created.Room, PeerID: "guest-peer"})
	joined := mustRead(t, guestConn)
	if joined.Type != "room_joined" || joined.HostToken != "" {
		t.Fatalf("expected room_joined without hostToken, got %+v", joined)
	}
	_ = mustRead(t, hostConn) // peer_joined

	// 3. Host temporarily disconnects while guest keeps room alive
	_ = hostConn.Close()
	left := mustRead(t, guestConn)
	if left.Type != "peer_left" || left.PeerID != "host-peer" {
		t.Fatalf("expected peer_left for host-peer, got %+v", left)
	}

	// 4. Attacker trying to reclaim vacated host-peer without or with wrong hostToken is rejected
	attackerConn, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial attackerConn: %v", err)
	}
	defer attackerConn.Close()
	mustSend(t, attackerConn, SignalEnvelope{Type: "join_room", Room: created.Room, PeerID: "host-peer"})
	noTokenErr := mustRead(t, attackerConn)
	if noTokenErr.Type != "error" || !strings.Contains(noTokenErr.Error, "hostToken") {
		t.Fatalf("expected hostToken rejection without token, got %+v", noTokenErr)
	}
	mustSend(t, attackerConn, SignalEnvelope{
		Type:      "join_room",
		Room:      created.Room,
		PeerID:    "host-peer",
		HostToken: strings.Repeat("0", 64),
	})
	wrongTokenErr := mustRead(t, attackerConn)
	if wrongTokenErr.Type != "error" || !strings.Contains(wrongTokenErr.Error, "hostToken") {
		t.Fatalf("expected hostToken rejection with wrong token, got %+v", wrongTokenErr)
	}

	// 5. Genuine host reclaims host-peer using the original hostToken
	rejoinConn, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial rejoinConn: %v", err)
	}
	defer rejoinConn.Close()
	mustSend(t, rejoinConn, SignalEnvelope{
		Type:      "join_room",
		Room:      created.Room,
		PeerID:    "host-peer",
		HostToken: created.HostToken,
	})
	rejoined := mustRead(t, rejoinConn)
	if rejoined.Type != "room_joined" || rejoined.PeerID != "host-peer" {
		t.Fatalf("expected genuine host reclaim to succeed, got %+v", rejoined)
	}

	// 6. /healthz rejects non-GET/HEAD methods even with bounded body wrapper
	postResp, err := http.Post(ts.URL+"/healthz", "text/plain", strings.NewReader(strings.Repeat("x", maxHTTPBodyBytes+512)))
	if err != nil {
		t.Fatalf("healthz POST failed: %v", err)
	}
	if postResp.StatusCode != http.StatusMethodNotAllowed {
		t.Fatalf("expected 405 on POST /healthz, got %d", postResp.StatusCode)
	}
	_ = postResp.Body.Close()
}

func TestSignalingHostIDAndLanOrigins(t *testing.T) {
	srv := NewSignalingServer(5 * time.Minute)
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()
	addr := strings.TrimPrefix(ts.URL, "http://")

	// Authoritative hostId in room_created and room_joined, stripped on relay
	hostConn, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial host: %v", err)
	}
	defer hostConn.Close()
	mustSend(t, hostConn, SignalEnvelope{Type: "create_room", PeerID: "host-auth"})
	created := mustRead(t, hostConn)
	if created.Type != "room_created" || created.HostID != "host-auth" {
		t.Fatalf("expected room_created with hostId=host-auth, got %+v", created)
	}

	g1, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial g1: %v", err)
	}
	defer g1.Close()
	mustSend(t, g1, SignalEnvelope{Type: "join_room", Room: created.Room, PeerID: "guest-1"})
	j1 := mustRead(t, g1)
	if j1.Type != "room_joined" || j1.HostID != "host-auth" {
		t.Fatalf("expected room_joined with hostId=host-auth for g1, got %+v", j1)
	}
	_ = mustRead(t, hostConn) // peer_joined

	g2, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial g2: %v", err)
	}
	defer g2.Close()
	mustSend(t, g2, SignalEnvelope{Type: "join_room", Room: created.Room, PeerID: "guest-2"})
	j2 := mustRead(t, g2)
	if j2.Type != "room_joined" || j2.HostID != "host-auth" {
		t.Fatalf("expected room_joined with hostId=host-auth for g2, got %+v", j2)
	}
	_ = mustRead(t, hostConn)
	_ = mustRead(t, g1)

	// Spoofed hostId on relay envelope must be stripped by server
	mustSend(t, g1, SignalEnvelope{
		Type:    "relay",
		Target:  "guest-2",
		HostID:  "guest-1",
		Payload: json.RawMessage(`{"kind":"ping"}`),
	})
	relayed := mustRead(t, g2)
	if relayed.HostID != "" || relayed.PeerID != "guest-1" {
		t.Fatalf("expected relay to clear HostID and preserve PeerID, got %+v", relayed)
	}

	// LAN private/link-local IPs and .local mDNS origins are allowed for phone-hosted web sessions
	allowed := []string{
		"https://senorsunday.github.io",
		"http://localhost:8080",
		"http://127.0.0.1:8080",
		"http://[::1]:8080",
		"http://192.168.1.42:8080",
		"https://192.168.1.42:8443",
		"http://10.0.0.5:8080",
		"http://172.16.4.2:8080",
		"http://169.254.1.20:8080",
		"http://pixel-phone.local:8080",
		"https://my.host.local:8443",
	}
	for _, origin := range allowed {
		if !isAllowedBrowserOrigin(origin) {
			t.Fatalf("expected origin %q to be allowed", origin)
		}
	}

	rejected := []string{
		"http://senorsunday.github.io",
		"https://evil.example.com",
		"http://8.8.8.8:8080",
		"http://1.1.1.1:8080",
		"http://.local:8080",
		"http://bad..host.local:8080",
		"http://-bad.local:8080",
		"ftp://192.168.1.42",
	}
	for _, origin := range rejected {
		if isAllowedBrowserOrigin(origin) {
			t.Fatalf("expected origin %q to be rejected", origin)
		}
	}
}




func TestReturningHostTakesOverItsDeadConnection(t *testing.T) {
	srv := NewSignalingServer(5 * time.Minute)
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()
	addr := strings.TrimPrefix(ts.URL, "http://")
	dial := func() *wsConn {
		conn, err := dialWebSocket(addr, "/ws")
		if err != nil {
			t.Fatalf("dial: %v", err)
		}
		return conn
	}

	oldHost := dial()
	defer oldHost.Close()
	mustSend(t, oldHost, SignalEnvelope{Type: "create_room", PeerID: "host-peer"})
	created := mustRead(t, oldHost)
	guest := dial()
	defer guest.Close()
	mustSend(t, guest, SignalEnvelope{Type: "join_room", Room: created.Room, PeerID: "guest-peer"})
	_ = mustRead(t, guest)
	_ = mustRead(t, oldHost) // peer_joined

	// Without the token the seat stays with the connection that has it.
	newHost := dial()
	defer newHost.Close()
	mustSend(t, newHost, SignalEnvelope{Type: "join_room", Room: created.Room, PeerID: "host-peer", HostToken: strings.Repeat("0", 64)})
	if got := mustRead(t, newHost); got.Type != "error" || !strings.Contains(got.Error, "already active") {
		t.Fatalf("expected the wrong token to be refused, got %+v", got)
	}

	mustSend(t, newHost, SignalEnvelope{Type: "join_room", Room: created.Room, PeerID: "host-peer", HostToken: created.HostToken})
	if got := mustRead(t, newHost); got.Type != "room_joined" || got.HostID != "host-peer" || len(got.Peers) != 2 {
		t.Fatalf("expected the host to be back in its room, got %+v", got)
	}
	if got := mustRead(t, oldHost); got.Type != "error" || got.Error != hostElsewhereError {
		t.Fatalf("expected the old connection to hear why it ends, got %+v", got)
	}
	// The guest hears exactly one departure and one arrival, also after the old connection has gone.
	for _, want := range []string{"peer_left", "peer_joined"} {
		if got := mustRead(t, guest); got.Type != want || got.PeerID != "host-peer" {
			t.Fatalf("expected %s for the host, got %+v", want, got)
		}
	}
	_ = oldHost.Close()
	time.Sleep(50 * time.Millisecond)
	mustSend(t, newHost, SignalEnvelope{Type: "relay", Target: "guest-peer", Payload: json.RawMessage(`{"n":1}`)})
	if got := mustRead(t, guest); got.Type != "relay" {
		t.Fatalf("expected the relayed message next, got %+v", got)
	}
}

func TestHostGetsItsRoomCodeBackAfterARestart(t *testing.T) {
	token := strings.Repeat("ab", 32)
	srv := NewSignalingServer(5 * time.Minute) // Knows no rooms, like a server that has just restarted
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()
	addr := strings.TrimPrefix(ts.URL, "http://")
	send := func(env SignalEnvelope) SignalEnvelope {
		conn, err := dialWebSocket(addr, "/ws")
		if err != nil {
			t.Fatalf("dial: %v", err)
		}
		t.Cleanup(func() { _ = conn.Close() })
		mustSend(t, conn, env)
		return mustRead(t, conn)
	}

	if got := send(SignalEnvelope{Type: "create_room", PeerID: "host-peer", Room: "K7M9PQ", HostToken: token}); got.Type != "room_created" || got.Room != "K7M9PQ" || got.HostToken != token {
		t.Fatalf("expected the old code and token, got %+v", got)
	}
	if got := send(SignalEnvelope{Type: "join_room", Room: "K7M9PQ", PeerID: "guest-peer"}); got.Type != "room_joined" || got.HostID != "host-peer" {
		t.Fatalf("expected a guest to find the room again, got %+v", got)
	}
	// A code in use, or a claim without a proper token, gets a fresh room instead.
	for _, claim := range []SignalEnvelope{
		{Type: "create_room", PeerID: "other", Room: "K7M9PQ", HostToken: strings.Repeat("cd", 32)},
		{Type: "create_room", PeerID: "other", Room: "ZZZZZZ", HostToken: "short"},
		{Type: "create_room", PeerID: "other", Room: "ZZZZZZ"},
	} {
		if got := send(claim); got.Type != "room_created" || got.Room == claim.Room || got.HostToken == claim.HostToken || len(got.HostToken) != 64 {
			t.Fatalf("expected a fresh room for %+v, got %+v", claim, got)
		}
	}
}
