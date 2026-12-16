package main

import (
	"bufio"
	"context"
	"net"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestJoinFailuresKeepCurrentMembership(t *testing.T) {
	srv := NewSignalingServer(5 * time.Minute)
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
	if created.Type != "room_created" {
		t.Fatalf("unexpected: %+v", created)
	}

	// The sole host re-joining its own room on the same socket is a no-op, not "room not found".
	mustSend(t, host, SignalEnvelope{Type: "join_room", Room: created.Room, PeerID: "host"})
	if env := mustRead(t, host); env.Type != "room_joined" || env.Room != created.Room {
		t.Fatalf("same-room rejoin should succeed, got %+v", env)
	}

	// A switch to a missing room fails without dropping the current room.
	mustSend(t, host, SignalEnvelope{Type: "join_room", Room: "ZZZZZZ", PeerID: "host"})
	if env := mustRead(t, host); env.Type != "error" {
		t.Fatalf("expected error for missing room, got %+v", env)
	}

	guest, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial guest: %v", err)
	}
	defer guest.Close()
	mustSend(t, guest, SignalEnvelope{Type: "join_room", Room: created.Room, PeerID: "guest"})
	if env := mustRead(t, guest); env.Type != "room_joined" {
		t.Fatalf("invite should still work after failed switch, got %+v", env)
	}
	if env := mustRead(t, host); env.Type != "peer_joined" || env.PeerID != "guest" {
		t.Fatalf("host should still be in the room, got %+v", env)
	}
}

func TestShutdownClosesUpgradedConnections(t *testing.T) {
	srv := NewSignalingServer(5 * time.Minute)
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()
	addr := strings.TrimPrefix(ts.URL, "http://")

	c, err := dialWebSocket(addr, "/ws")
	if err != nil {
		t.Fatalf("dial: %v", err)
	}
	defer c.Close()
	mustSend(t, c, SignalEnvelope{Type: "create_room", PeerID: "p1"})
	if env := mustRead(t, c); env.Type != "room_created" {
		t.Fatalf("unexpected: %+v", env)
	}

	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	if err := srv.Shutdown(ctx); err != nil {
		t.Fatalf("shutdown should drain within the deadline: %v", err)
	}
	if _, err := c.ReadText(MaxMessageBytes); err == nil {
		t.Fatalf("expected the connection to be closed after shutdown")
	}
	if _, err := dialWebSocket(addr, "/ws"); err == nil {
		t.Fatalf("expected new upgrades to be refused while draining")
	}
}

func TestShutdownDeadlineInterruptsBlockedWriter(t *testing.T) {
	srv := NewSignalingServer(5 * time.Minute)
	serverSide, peerSide := net.Pipe() // writes block until the peer reads, and this peer never reads
	defer peerSide.Close()
	conn := &wsConn{conn: serverSide, br: bufio.NewReader(serverSide), bw: bufio.NewWriter(serverSide)}
	if !srv.trackConn(conn) {
		t.Fatal("trackConn refused")
	}
	// The handler: its read ends once the socket is closed.
	go func() {
		buf := make([]byte, 1)
		for {
			if _, err := serverSide.Read(buf); err != nil {
				break
			}
		}
		srv.untrackConn(conn)
	}()
	// A writer stuck on a non-reading peer holds writeMu with its own longer timeout.
	writerStarted := make(chan struct{})
	go func() {
		conn.writeMu.Lock()
		close(writerStarted)
		_ = conn.writeFrameLocked(opTextFrame, make([]byte, 64*1024))
		conn.writeMu.Unlock()
	}()
	<-writerStarted

	ctx, cancel := context.WithTimeout(context.Background(), 300*time.Millisecond)
	defer cancel()
	start := time.Now()
	_ = srv.Shutdown(ctx)
	if elapsed := time.Since(start); elapsed > 3*time.Second {
		t.Fatalf("shutdown took %v; the deadline must interrupt the blocked writer", elapsed)
	}
}
