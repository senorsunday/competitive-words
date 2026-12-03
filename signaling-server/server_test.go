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

	// Legacy targeted offer relay peer-1 -> peer-2 remains supported
	mustSend(t, c1, SignalEnvelope{
		Type:    "offer",
		Target:  "peer-2",
		Payload: json.RawMessage(`{"sdp":"v=0..."}`),
	})
	offerAt2 := mustRead(t, c2)
	if offerAt2.Type != "offer" || offerAt2.PeerID != "peer-1" || string(offerAt2.Payload) != `{"sdp":"v=0..."}` {
		t.Fatalf("unexpected relayed offer: %+v", offerAt2)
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
