package main

import (
	"crypto/rand"
	"encoding/json"
	"math/big"
	"net/http"
	"strings"
	"sync"
	"time"
)

const (
	MaxPeersPerRoom = 4
	MaxMessageBytes = 256 * 1024
	DefaultRoomTTL  = 60 * time.Minute
	roomCodeChars   = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // Excludes ambiguous 0/O/1/I
)

type SignalEnvelope struct {
	Type         string          `json:"type"`                   // create_room | join_room | relay | offer | answer | ice | room_created | room_joined | peer_joined | peer_left | error
	Room         string          `json:"room,omitempty"`         // 6-char Room Code
	PeerID       string          `json:"peerId,omitempty"`       // Sender's peer ID
	Target       string          `json:"target,omitempty"`       // Destination peer ID (empty broadcasts to room)
	Payload      json.RawMessage `json:"payload,omitempty"`      // Opaque E2E-encrypted relay payload or legacy SDP/ICE JSON
	Peers        []string        `json:"peers,omitempty"`        // Peer IDs currently in room
	Capabilities []string        `json:"capabilities,omitempty"` // Server-supported features (e.g. ["relay"])
	Error        string          `json:"error,omitempty"`
}

type room struct {
	code       string
	peers      map[string]*wsConn
	lastActive time.Time
}

type SignalingServer struct {
	mu      sync.Mutex
	rooms   map[string]*room
	roomTTL time.Duration
	nowFunc func() time.Time
}

func NewSignalingServer(roomTTL time.Duration) *SignalingServer {
	if roomTTL <= 0 {
		roomTTL = DefaultRoomTTL
	}
	return &SignalingServer{
		rooms:   make(map[string]*room),
		roomTTL: roomTTL,
		nowFunc: time.Now,
	}
}

func (s *SignalingServer) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("/healthz", s.handleHealth)
	mux.HandleFunc("/ws", s.handleWS)
	return mux
}

func (s *SignalingServer) handleHealth(w http.ResponseWriter, r *http.Request) {
	s.mu.Lock()
	count := len(s.rooms)
	s.mu.Unlock()
	w.Header().Set("Content-Type", "application/json")
	_ = json.NewEncoder(w).Encode(map[string]any{
		"status":      "ok",
		"activeRooms": count,
	})
}

func (s *SignalingServer) CleanupExpiredRooms() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	now := s.nowFunc()
	removed := 0
	for code, rm := range s.rooms {
		if now.Sub(rm.lastActive) > s.roomTTL {
			for _, conn := range rm.peers {
				_ = conn.Close()
			}
			delete(s.rooms, code)
			removed++
		}
	}
	return removed
}

func (s *SignalingServer) handleWS(w http.ResponseWriter, r *http.Request) {
	conn, err := upgradeWebSocket(w, r)
	if err != nil {
		return
	}
	defer func() { _ = conn.Close() }()

	var currentRoom string
	var currentPeerID string

	defer func() {
		if currentRoom != "" && currentPeerID != "" {
			s.removePeer(currentRoom, currentPeerID, conn)
		}
	}()

	for {
		raw, err := conn.ReadText(MaxMessageBytes)
		if err != nil {
			return
		}
		var env SignalEnvelope
		if err := json.Unmarshal(raw, &env); err != nil {
			s.sendEnvelope(conn, SignalEnvelope{Type: "error", Error: "malformed JSON"})
			continue
		}

		switch env.Type {
		case "create_room":
			if env.PeerID == "" {
				s.sendEnvelope(conn, SignalEnvelope{Type: "error", Error: "peerId required"})
				continue
			}
			if currentRoom != "" {
				s.removePeer(currentRoom, currentPeerID, conn)
			}
			code := s.createRoom(env.PeerID, conn)
			currentRoom = code
			currentPeerID = env.PeerID
			s.sendEnvelope(conn, SignalEnvelope{
				Type:         "room_created",
				Room:         code,
				PeerID:       env.PeerID,
				Peers:        []string{env.PeerID},
				Capabilities: []string{"relay"},
			})

		case "join_room":
			code := strings.ToUpper(strings.TrimSpace(env.Room))
			if code == "" || env.PeerID == "" {
				s.sendEnvelope(conn, SignalEnvelope{Type: "error", Error: "room and peerId required"})
				continue
			}
			if currentRoom != "" {
				s.removePeer(currentRoom, currentPeerID, conn)
			}
			existingPeers, others, joinErr := s.joinRoom(code, env.PeerID, conn)
			if joinErr != "" {
				s.sendEnvelope(conn, SignalEnvelope{Type: "error", Room: code, Error: joinErr})
				continue
			}
			currentRoom = code
			currentPeerID = env.PeerID
			s.sendEnvelope(conn, SignalEnvelope{
				Type:         "room_joined",
				Room:         code,
				PeerID:       env.PeerID,
				Peers:        existingPeers,
				Capabilities: []string{"relay"},
			})
			for _, otherConn := range others {
				s.sendEnvelope(otherConn, SignalEnvelope{
					Type:   "peer_joined",
					Room:   code,
					PeerID: env.PeerID,
				})
			}

		case "relay", "offer", "answer", "ice":
			if currentRoom == "" || currentPeerID == "" {
				s.sendEnvelope(conn, SignalEnvelope{Type: "error", Error: "must join a room first"})
				continue
			}
			env.Room = currentRoom
			env.PeerID = currentPeerID
			s.relaySignal(currentRoom, env)

		default:
			s.sendEnvelope(conn, SignalEnvelope{Type: "error", Error: "unknown message type"})
		}
	}
}

func (s *SignalingServer) createRoom(peerID string, conn *wsConn) string {
	s.mu.Lock()
	defer s.mu.Unlock()
	for {
		code := generateRoomCode()
		if _, exists := s.rooms[code]; !exists {
			s.rooms[code] = &room{
				code:       code,
				peers:      map[string]*wsConn{peerID: conn},
				lastActive: s.nowFunc(),
			}
			return code
		}
	}
}

func (s *SignalingServer) joinRoom(code, peerID string, conn *wsConn) ([]string, []*wsConn, string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	rm, exists := s.rooms[code]
	if !exists {
		return nil, nil, "room not found"
	}
	if s.nowFunc().Sub(rm.lastActive) > s.roomTTL {
		delete(s.rooms, code)
		return nil, nil, "room expired"
	}
	if _, already := rm.peers[peerID]; !already && len(rm.peers) >= MaxPeersPerRoom {
		return nil, nil, "room full (max 4 peers)"
	}

	others := make([]*wsConn, 0, len(rm.peers))
	for id, c := range rm.peers {
		if id != peerID {
			others = append(others, c)
		}
	}
	rm.peers[peerID] = conn
	rm.lastActive = s.nowFunc()

	peerIDs := make([]string, 0, len(rm.peers))
	for id := range rm.peers {
		peerIDs = append(peerIDs, id)
	}
	return peerIDs, others, ""
}

func (s *SignalingServer) relaySignal(code string, env SignalEnvelope) {
	s.mu.Lock()
	rm, exists := s.rooms[code]
	if !exists {
		s.mu.Unlock()
		return
	}
	rm.lastActive = s.nowFunc()
	var targets []*wsConn
	if env.Target != "" {
		if dest, ok := rm.peers[env.Target]; ok {
			targets = append(targets, dest)
		}
	} else {
		for id, c := range rm.peers {
			if id != env.PeerID {
				targets = append(targets, c)
			}
		}
	}
	s.mu.Unlock()

	for _, dest := range targets {
		s.sendEnvelope(dest, env)
	}
}

func (s *SignalingServer) removePeer(code, peerID string, conn *wsConn) {
	s.mu.Lock()
	rm, exists := s.rooms[code]
	if !exists {
		s.mu.Unlock()
		return
	}
	if current, ok := rm.peers[peerID]; ok && current == conn {
		delete(rm.peers, peerID)
	}
	remaining := make([]*wsConn, 0, len(rm.peers))
	for _, c := range rm.peers {
		remaining = append(remaining, c)
	}
	if len(rm.peers) == 0 {
		delete(s.rooms, code)
	}
	s.mu.Unlock()

	for _, c := range remaining {
		s.sendEnvelope(c, SignalEnvelope{
			Type:   "peer_left",
			Room:   code,
			PeerID: peerID,
		})
	}
}

func (s *SignalingServer) sendEnvelope(conn *wsConn, env SignalEnvelope) {
	data, err := json.Marshal(env)
	if err != nil {
		return
	}
	_ = conn.WriteText(data)
}

func generateRoomCode() string {
	b := make([]byte, 6)
	max := big.NewInt(int64(len(roomCodeChars)))
	for i := range b {
		n, _ := rand.Int(rand.Reader, max)
		b[i] = roomCodeChars[n.Int64()]
	}
	return string(b)
}
