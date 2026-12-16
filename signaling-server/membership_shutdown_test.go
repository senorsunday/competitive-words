package main

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"net"
	"net/http/httptest"
	"strings"
	"sync"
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
	writerDone := make(chan struct{})
	go func() {
		defer close(writerDone)
		conn.writeMu.Lock()
		close(writerStarted)
		_ = conn.writeFrameLocked(opTextFrame, make([]byte, 64*1024))
		conn.writeMu.Unlock()
	}()
	<-writerStarted

	ctx, cancel := context.WithTimeout(context.Background(), 300*time.Millisecond)
	defer cancel()
	start := time.Now()
	if err := srv.Shutdown(ctx); !errors.Is(err, context.DeadlineExceeded) {
		t.Fatalf("shutdown with a blocked writer should end at its deadline, got %v", err)
	}
	if elapsed := time.Since(start); elapsed > 3*time.Second {
		t.Fatalf("shutdown took %v; the deadline must interrupt the blocked writer", elapsed)
	}
	// The forced close must also release the blocked writer, before the peer side is closed.
	select {
	case <-writerDone:
	case <-time.After(3 * time.Second):
		t.Fatal("the blocked writer did not exit after shutdown closed its socket")
	}
}

// writeSignalConn reports its first write, so a test can wait for a write to begin instead of sleeping.
type writeSignalConn struct {
	net.Conn
	once    sync.Once
	writing chan struct{}
}

func (c *writeSignalConn) Write(p []byte) (int, error) {
	c.once.Do(func() { close(c.writing) })
	return c.Conn.Write(p)
}

func pipeConns() (server *wsConn, client *wsConn) {
	a, b := net.Pipe()
	server = &wsConn{conn: a, br: bufio.NewReader(a), bw: bufio.NewWriter(a)}
	client = &wsConn{conn: b, br: bufio.NewReader(b), bw: bufio.NewWriter(b), isClient: true}
	return server, client
}

// A guest must see the old host leave before its replacement joins, even when the departure is
// still being written (slow guest) as the replacement connection reclaims the host's peer ID.
func TestMembershipNotificationsKeepRoomOrder(t *testing.T) {
	srv := NewSignalingServer(5 * time.Minute)
	hostSrv, _ := pipeConns()
	guestRaw, guestPeer := net.Pipe()
	guestWire := &writeSignalConn{Conn: guestRaw, writing: make(chan struct{})}
	guestSrv := &wsConn{conn: guestWire, br: bufio.NewReader(guestWire), bw: bufio.NewWriter(guestWire)}
	guestClient := &wsConn{conn: guestPeer, br: bufio.NewReader(guestPeer), bw: bufio.NewWriter(guestPeer), isClient: true}
	code, hostToken, errMsg := srv.createRoom("host", hostSrv)
	if errMsg != "" {
		t.Fatalf("create: %s", errMsg)
	}
	if _, _, errMsg := srv.joinRoom(code, "guest", "", guestSrv); errMsg != "" {
		t.Fatalf("join: %s", errMsg)
	}
	// The guest's peer_joined for itself was queued for the host only; nothing is queued for the guest.

	// The old host leaves; nobody reads the guest's pipe yet, so this flush blocks mid-write.
	leftDone := make(chan struct{})
	go func() {
		srv.removePeer(code, "host", hostSrv)
		close(leftDone)
	}()
	// Wait until the guest's socket is being written (peer_left), with a deadline.
	select {
	case <-guestWire.writing:
	case <-time.After(3 * time.Second):
		t.Fatal("peer_left was never written to the guest")
	}

	// The replacement reclaims the host slot while peer_left is still being written.
	replacement, _ := pipeConns()
	_, others, errMsg := srv.joinRoom(code, "host", hostToken, replacement)
	if errMsg != "" {
		t.Fatalf("reclaim: %s", errMsg)
	}
	for _, c := range others {
		srv.flush(c) // returns at once: the departure's writer still owns the queue
	}

	got := make([]SignalEnvelope, 0, 2)
	for len(got) < 2 {
		_ = guestClient.conn.SetReadDeadline(time.Now().Add(2 * time.Second))
		raw, err := guestClient.ReadText(MaxMessageBytes)
		if err != nil {
			t.Fatalf("read: %v", err)
		}
		var env SignalEnvelope
		if err := json.Unmarshal(raw, &env); err != nil {
			t.Fatalf("decode: %v", err)
		}
		got = append(got, env)
	}
	<-leftDone
	if got[0].Type != "peer_left" || got[1].Type != "peer_joined" || got[1].PeerID != "host" {
		t.Fatalf("expected peer_left then peer_joined, got %+v", got)
	}
}
