package main

import (
	"errors"
	"net"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

// A browser player sends nothing while waiting, but its browser answers the server's pings.
func TestQuietPeerThatAnswersPingsStaysConnected(t *testing.T) {
	srv := NewSignalingServer(5 * time.Minute)
	srv.readTimeout = 300 * time.Millisecond
	srv.pingInterval = 100 * time.Millisecond
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()
	addr := strings.TrimPrefix(ts.URL, "http://")

	host, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial host: %v", err)
	}
	defer host.Close()
	mustSend(t, host, SignalEnvelope{Type: "create_room", PeerID: "host"})
	created := mustRead(t, host)

	// Reading answers pings and sends nothing else, for four times the read timeout.
	_, err = host.ReadTextWithOptions(MaxMessageBytes, 1200*time.Millisecond, false)
	var netErr net.Error
	if !errors.As(err, &netErr) || !netErr.Timeout() {
		t.Fatalf("quiet host should still be connected, got %v", err)
	}

	guest, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial guest: %v", err)
	}
	defer guest.Close()
	mustSend(t, guest, SignalEnvelope{Type: "join_room", Room: created.Room, PeerID: "guest"})
	if env := mustRead(t, guest); env.Type != "room_joined" {
		t.Fatalf("the quiet host's room should still exist, got %+v", env)
	}
}

func TestPeerThatNeverAnswersPingsIsDropped(t *testing.T) {
	srv := NewSignalingServer(5 * time.Minute)
	srv.readTimeout = 300 * time.Millisecond
	srv.pingInterval = 100 * time.Millisecond
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()

	host, err := dialWebSocket(strings.TrimPrefix(ts.URL, "http://"), "/ws")
	if err != nil {
		t.Fatalf("dial host: %v", err)
	}
	defer host.Close()
	mustSend(t, host, SignalEnvelope{Type: "create_room", PeerID: "host"})
	_ = mustRead(t, host)

	deadline := time.Now().Add(3 * time.Second)
	for {
		srv.mu.Lock()
		rooms := len(srv.rooms)
		srv.mu.Unlock()
		if rooms == 0 {
			return
		}
		if time.Now().After(deadline) {
			t.Fatal("a peer that stopped answering should be dropped")
		}
		time.Sleep(20 * time.Millisecond)
	}
}
