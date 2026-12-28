package main

import (
	"context"
	"crypto/rand"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"errors"
	"math/big"
	"net"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"
	"unicode"
)

const (
	MaxPeersPerRoom      = 4
	MaxActiveRooms       = 10_000
	MaxTotalConns        = 4096
	MaxConnsPerIP        = 64
	MaxPeerIDLength      = 128
	MaxMessageBytes      = 256 * 1024
	maxHTTPBodyBytes     = 4096
	DefaultRoomTTL       = 60 * time.Minute
	DefaultPreJoinTTL    = 30 * time.Second
	maxPreJoinErrors     = 8
	maxRateLimiterKeys   = 10_000
	rateLimiterStaleAge  = 10 * time.Minute
	roomCodeChars        = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // Excludes ambiguous 0/O/1/I
)

type SignalEnvelope struct {
	Type         string          `json:"type"`                   // create_room | join_room | relay | room_created | room_joined | peer_joined | peer_left | error
	Room         string          `json:"room,omitempty"`         // 6-char Room Code
	PeerID       string          `json:"peerId,omitempty"`       // Sender's peer ID
	Target       string          `json:"target,omitempty"`       // Destination peer ID (empty broadcasts to room)
	HostID       string          `json:"hostId,omitempty"`       // Authoritative room host peer ID
	HostToken    string          `json:"hostToken,omitempty"`    // Creator-only secret token required to reclaim vacated host peerId
	Payload      json.RawMessage `json:"payload,omitempty"`      // Opaque E2E-encrypted relay payload
	Peers        []string        `json:"peers,omitempty"`        // Peer IDs currently in room
	Capabilities []string        `json:"capabilities,omitempty"` // Server-supported features (e.g. ["relay"])
	Error        string          `json:"error,omitempty"`
}

type tokenBucket struct {
	tokens     float64
	lastRefill time.Time
}

type ipRateLimiter struct {
	mu      sync.Mutex
	rate    float64 // tokens per second
	burst   float64
	buckets map[string]*tokenBucket
}

func newIPRateLimiter(ratePerSec, burst float64) *ipRateLimiter {
	return &ipRateLimiter{
		rate:    ratePerSec,
		burst:   burst,
		buckets: make(map[string]*tokenBucket),
	}
}

func (l *ipRateLimiter) Allow(key string, now time.Time) bool {
	l.mu.Lock()
	defer l.mu.Unlock()
	b, ok := l.buckets[key]
	if !ok {
		if len(l.buckets) >= maxRateLimiterKeys {
			l.pruneLocked(now)
			if len(l.buckets) >= maxRateLimiterKeys {
				return false
			}
		}
		b = &tokenBucket{tokens: l.burst, lastRefill: now}
		l.buckets[key] = b
	}
	elapsed := now.Sub(b.lastRefill).Seconds()
	if elapsed > 0 {
		b.tokens += elapsed * l.rate
		if b.tokens > l.burst {
			b.tokens = l.burst
		}
		b.lastRefill = now
	}
	if b.tokens < 1.0 {
		return false
	}
	b.tokens -= 1.0
	return true
}

func (l *ipRateLimiter) Prune(now time.Time) {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.pruneLocked(now)
}

func (l *ipRateLimiter) pruneLocked(now time.Time) {
	for k, b := range l.buckets {
		if now.Sub(b.lastRefill) > rateLimiterStaleAge {
			delete(l.buckets, k)
		}
	}
}

type room struct {
	code       string
	hostID     string
	hostToken  string
	peers      map[string]*wsConn
	lastActive time.Time
}

type SignalingServer struct {
	mu              sync.Mutex
	rooms           map[string]*room
	roomTTL         time.Duration
	readTimeout     time.Duration // How long a joined peer may stay silent, pongs included
	pingInterval    time.Duration // Must be shorter than readTimeout
	maxRooms        int
	maxTotalConns   int
	maxConnsPerIP   int
	totalConns      int
	connsByIP       map[string]int
	upgradeLimiter  *ipRateLimiter
	createLimiter   *ipRateLimiter

	crashIPLimiter    *ipRateLimiter // Per client IP
	crashTotalLimiter *ipRateLimiter // Single key: caps what all senders together can write to the log
	logCrash          func(line string)

	trustFlyIP      bool
	trustXFF        bool
	nowFunc         func() time.Time

	// Upgraded connections, tracked so shutdown can close them: http.Server.Shutdown ignores hijacked conns.
	activeConns map[*wsConn]struct{}
	handlers    sync.WaitGroup
	draining    bool

	turnAlerts *turnAlerter // Cloud Game turn alerts; nil while no Firebase service account is configured
}

func NewSignalingServer(roomTTL time.Duration) *SignalingServer {
	if roomTTL <= 0 {
		roomTTL = DefaultRoomTTL
	}
	return &SignalingServer{
		rooms:          make(map[string]*room),
		roomTTL:        roomTTL,
		readTimeout:    defaultReadTimeout,
		pingInterval:   defaultPingInterval,
		maxRooms:       MaxActiveRooms,
		maxTotalConns:  MaxTotalConns,
		maxConnsPerIP:  MaxConnsPerIP,
		connsByIP:      make(map[string]int),
		upgradeLimiter: newIPRateLimiter(1.0, 30.0),
		createLimiter:  newIPRateLimiter(0.5, 15.0),
		crashIPLimiter:    newIPRateLimiter(1.0/60, 5.0),
		crashTotalLimiter: newIPRateLimiter(0.5, 60.0),
		logCrash:          logCrashLine,
		trustFlyIP:     strings.TrimSpace(os.Getenv("FLY_APP_NAME")) != "" || os.Getenv("TRUST_FLY_CLIENT_IP") == "1",
		trustXFF:       os.Getenv("TRUST_X_FORWARDED_FOR") == "1",
		nowFunc:        time.Now,
		activeConns:    make(map[*wsConn]struct{}),
	}
}

// trackConn registers an upgraded connection. It returns false once shutdown has begun.
func (s *SignalingServer) trackConn(conn *wsConn) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.draining {
		return false
	}
	s.activeConns[conn] = struct{}{}
	s.handlers.Add(1)
	return true
}

func (s *SignalingServer) untrackConn(conn *wsConn) {
	s.mu.Lock()
	delete(s.activeConns, conn)
	s.mu.Unlock()
	s.handlers.Done()
}

// Shutdown stops admitting WebSocket upgrades, sends every open connection a close frame
// (1001 going away), and waits for the handlers until ctx ends. Connections still open at the
// deadline are force-closed.
func (s *SignalingServer) Shutdown(ctx context.Context) error {
	s.mu.Lock()
	s.draining = true
	conns := make([]*wsConn, 0, len(s.activeConns))
	for c := range s.activeConns {
		conns = append(conns, c)
	}
	s.mu.Unlock()

	// The deadline must be able to interrupt a close-frame write that is stuck behind another
	// writer (which holds writeMu with its own, longer timeout), so watch it before writing.
	// Closing the socket needs no writeMu and fails any blocked write.
	forceCloseAll := func() {
		s.mu.Lock()
		for c := range s.activeConns {
			_ = c.Close()
		}
		s.mu.Unlock()
		for _, c := range conns {
			_ = c.Close()
		}
	}
	stopWatch := make(chan struct{})
	watchDone := make(chan struct{})
	go func() {
		defer close(watchDone)
		select {
		case <-ctx.Done():
			forceCloseAll()
		case <-stopWatch:
		}
	}()

	goingAway := []byte{0x03, 0xE9} // status code 1001
	var writers sync.WaitGroup
	for _, c := range conns {
		writers.Add(1)
		go func(c *wsConn) {
			defer writers.Done()
			// One slow peer must not delay the close frame to the others. A socket whose
			// upgrade has not finished gets no WebSocket frame, only the close below.
			c.writeMu.Lock()
			if c.upgraded {
				_ = c.writeFrameLocked(opCloseFrame, goingAway)
			}
			c.writeMu.Unlock()
			// Closing the socket ends the handler's blocking read so it can clean up and return.
			_ = c.Close()
		}(c)
	}

	done := make(chan struct{})
	go func() {
		writers.Wait()
		s.handlers.Wait()
		close(done)
	}()
	select {
	case <-done:
		close(stopWatch)
		<-watchDone
		// The deadline may have passed while the handlers finished; report it if so.
		return ctx.Err()
	case <-ctx.Done():
		<-watchDone
		return ctx.Err()
	}
}

func (s *SignalingServer) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("/healthz", boundedHTTPHandler(s.handleHealth))
	mux.HandleFunc("/turn-alert", boundedHTTPHandler(s.handleTurnAlert))
	mux.HandleFunc("/ws", s.handleWS)
	mux.HandleFunc("/crash", s.handleCrashReport)
	return mux
}

func boundedHTTPHandler(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if r.Body != nil {
			r.Body = http.MaxBytesReader(w, r.Body, maxHTTPBodyBytes)
		}
		next(w, r)
	}
}

func setSecurityHeaders(w http.ResponseWriter) {
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("X-Frame-Options", "DENY")
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Referrer-Policy", "no-referrer")
}

func (s *SignalingServer) extractClientIP(r *http.Request) string {
	if s.trustFlyIP {
		if flyIP := strings.TrimSpace(r.Header.Get("Fly-Client-IP")); flyIP != "" {
			if ip := net.ParseIP(flyIP); ip != nil {
				return ip.String()
			}
		}
	}
	if s.trustXFF {
		if xff := strings.TrimSpace(r.Header.Get("X-Forwarded-For")); xff != "" {
			first := strings.TrimSpace(strings.Split(xff, ",")[0])
			if ip := net.ParseIP(first); ip != nil {
				return ip.String()
			}
		}
	}
	host, _, err := net.SplitHostPort(strings.TrimSpace(r.RemoteAddr))
	if err == nil && host != "" {
		return host
	}
	return strings.TrimSpace(r.RemoteAddr)
}

func (s *SignalingServer) handleHealth(w http.ResponseWriter, r *http.Request) {
	setSecurityHeaders(w)
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	s.mu.Lock()
	count := len(s.rooms)
	s.mu.Unlock()
	w.Header().Set("Content-Type", "application/json")
	_ = json.NewEncoder(w).Encode(map[string]any{
		"status":      "ok",
		"activeRooms": count,
		"turnAlerts":  s.turnAlerts != nil,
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

func (s *SignalingServer) PruneRateLimiters() {
	now := s.nowFunc()
	s.upgradeLimiter.Prune(now)
	s.createLimiter.Prune(now)
	if s.turnAlerts != nil {
		s.turnAlerts.prune()
	}
	s.crashIPLimiter.Prune(now)
	s.crashTotalLimiter.Prune(now)
}

func (s *SignalingServer) acquireConnSlot(clientIP string) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.maxTotalConns > 0 && s.totalConns >= s.maxTotalConns {
		return false
	}
	if s.maxConnsPerIP > 0 && s.connsByIP[clientIP] >= s.maxConnsPerIP {
		return false
	}
	s.totalConns++
	s.connsByIP[clientIP]++
	return true
}

func (s *SignalingServer) releaseConnSlot(clientIP string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.totalConns > 0 {
		s.totalConns--
	}
	if n := s.connsByIP[clientIP]; n <= 1 {
		delete(s.connsByIP, clientIP)
	} else {
		s.connsByIP[clientIP] = n - 1
	}
}

func (s *SignalingServer) handleWS(w http.ResponseWriter, r *http.Request) {
	setSecurityHeaders(w)
	clientIP := s.extractClientIP(r)
	if !s.upgradeLimiter.Allow(clientIP, s.nowFunc()) {
		http.Error(w, "rate limit exceeded", http.StatusTooManyRequests)
		return
	}
	if !s.acquireConnSlot(clientIP) {
		http.Error(w, "too many active connections", http.StatusTooManyRequests)
		return
	}
	s.mu.Lock()
	draining := s.draining
	s.mu.Unlock()
	if draining {
		s.releaseConnSlot(clientIP)
		http.Error(w, "server shutting down", http.StatusServiceUnavailable)
		return
	}
	// The socket is tracked from the moment it is hijacked, so Shutdown can close it even mid-handshake.
	conn, err := upgradeWebSocket(w, r, s.trackConn, s.untrackConn)
	if err != nil {
		s.releaseConnSlot(clientIP)
		return
	}
	defer func() {
		_ = conn.Close()
		s.releaseConnSlot(clientIP)
		s.untrackConn(conn)
	}()

	var currentRoom string
	var currentPeerID string
	preJoinErrors := 0
	msgLimiter := newIPRateLimiter(60.0, 120.0)

	defer func() {
		if currentRoom != "" && currentPeerID != "" {
			s.removePeer(currentRoom, currentPeerID, conn)
		}
	}()

	// Browsers can't send WebSocket pings, but they answer ours. The pongs keep a quiet player (waiting
	// in a lobby or for a slow turn) inside the read timeout, and a dead socket still runs into it.
	stopPings := make(chan struct{})
	defer close(stopPings)
	go func() {
		ticker := time.NewTicker(s.pingInterval)
		defer ticker.Stop()
		for {
			select {
			case <-ticker.C:
				if err := conn.writeFrame(opPingFrame, nil); err != nil {
					_ = conn.Close()
					return
				}
			case <-stopPings:
				return
			}
		}
	}()

	// Absolute pre-join deadline: retrying failed joins must not keep a pre-join slot forever.
	preJoinDeadline := time.Now().Add(DefaultPreJoinTTL)
	wasJoined := false
	for {
		readTimeout := s.readTimeout
		allowKeepalive := true
		if currentRoom == "" {
			if wasJoined {
				// Left a room: a fresh pre-join window starts now.
				preJoinDeadline = time.Now().Add(DefaultPreJoinTTL)
				wasJoined = false
			}
			readTimeout = time.Until(preJoinDeadline)
			if readTimeout <= 0 {
				return
			}
			allowKeepalive = false
		} else {
			wasJoined = true
		}
		raw, err := conn.ReadTextWithOptions(MaxMessageBytes, readTimeout, allowKeepalive)
		if err != nil {
			return
		}
		if !msgLimiter.Allow("self", s.nowFunc()) {
			s.sendEnvelope(conn, SignalEnvelope{Type: "error", Error: "message rate limit exceeded"})
			return
		}
		var env SignalEnvelope
		if err := json.Unmarshal(raw, &env); err != nil {
			s.sendEnvelope(conn, SignalEnvelope{Type: "error", Error: "malformed JSON"})
			if currentRoom == "" {
				preJoinErrors++
				if preJoinErrors >= maxPreJoinErrors {
					return
				}
			}
			continue
		}

		switch env.Type {
		case "create_room":
			peerID := strings.TrimSpace(env.PeerID)
			if !isValidPeerID(peerID) {
				s.sendEnvelope(conn, SignalEnvelope{Type: "error", Error: "valid peerId required (1-128 chars)"})
				if currentRoom == "" {
					preJoinErrors++
					if preJoinErrors >= maxPreJoinErrors {
						return
					}
				}
				continue
			}
			if !s.createLimiter.Allow(clientIP, s.nowFunc()) {
				s.sendEnvelope(conn, SignalEnvelope{Type: "error", Error: "room creation rate limit exceeded"})
				continue
			}
			// The switch is one step under s.mu: the new room is created, the old membership is dropped,
			// and room_created is queued in this socket's outbox. Anything the old room queued earlier is
			// delivered first, and nothing from it can follow. A failed create keeps the old membership.
			s.mu.Lock()
			code, hostToken, createErr := s.createRoomLocked(peerID, env.Room, env.HostToken, conn)
			var leftNotify []*wsConn
			if createErr != "" {
				s.enqueueLocked(conn, SignalEnvelope{Type: "error", Error: createErr})
			} else {
				if currentRoom != "" {
					leftNotify = s.removePeerLocked(currentRoom, currentPeerID, conn)
				}
				currentRoom = code
				currentPeerID = peerID
				s.enqueueLocked(conn, SignalEnvelope{
					Type:         "room_created",
					Room:         code,
					PeerID:       peerID,
					HostID:       peerID,
					HostToken:    hostToken,
					Peers:        []string{peerID},
					Capabilities: []string{"relay"},
				})
			}
			s.mu.Unlock()
			s.flush(conn)
			for _, c := range leftNotify {
				s.flush(c)
			}

		case "join_room":
			code := strings.ToUpper(strings.TrimSpace(env.Room))
			peerID := strings.TrimSpace(env.PeerID)
			if !isValidRoomCode(code) || !isValidPeerID(peerID) {
				s.sendEnvelope(conn, SignalEnvelope{Type: "error", Error: "valid 6-char room and peerId required"})
				if currentRoom == "" {
					preJoinErrors++
					if preJoinErrors >= maxPreJoinErrors {
						return
					}
				}
				continue
			}
			// Re-joining the current room as the same peer is a no-op that re-sends room_joined.
			sameMembership := currentRoom == code && currentPeerID == peerID
			// As with create_room, the switch is one step under s.mu and room_joined goes through the
			// outbox, so it follows everything the old room queued and precedes everything the new one
			// sends. A failed join keeps the old membership.
			s.mu.Lock()
			existingPeers, hostID, others, joinErr := s.joinRoomLocked(code, peerID, env.HostToken, conn)
			var leftNotify []*wsConn
			if joinErr != "" {
				s.enqueueLocked(conn, SignalEnvelope{Type: "error", Room: code, Error: joinErr})
			} else {
				if !sameMembership && currentRoom != "" {
					leftNotify = s.removePeerLocked(currentRoom, currentPeerID, conn)
				}
				currentRoom = code
				currentPeerID = peerID
				s.enqueueLocked(conn, SignalEnvelope{
					Type:         "room_joined",
					Room:         code,
					PeerID:       peerID,
					HostID:       hostID,
					Peers:        existingPeers,
					Capabilities: []string{"relay"},
				})
			}
			s.mu.Unlock()
			s.flush(conn)
			for _, c := range leftNotify {
				s.flush(c)
			}
			if joinErr != "" || sameMembership {
				continue
			}
			// peer_joined was queued during the join; deliver it in room order.
			for _, otherConn := range others {
				s.flush(otherConn)
			}

		case "relay":
			if currentRoom == "" || currentPeerID == "" {
				s.sendEnvelope(conn, SignalEnvelope{Type: "error", Error: "must join a room first"})
				preJoinErrors++
				if preJoinErrors >= maxPreJoinErrors {
					return
				}
				continue
			}
			env.Room = currentRoom
			env.PeerID = currentPeerID
			env.HostID = ""
			env.HostToken = ""
			s.relaySignal(currentRoom, env)

		default:
			s.sendEnvelope(conn, SignalEnvelope{Type: "error", Error: "unknown message type"})
			if currentRoom == "" {
				preJoinErrors++
				if preJoinErrors >= maxPreJoinErrors {
					return
				}
			}
		}
	}
}

func isValidPeerID(peerID string) bool {
	if peerID == "" || len(peerID) > MaxPeerIDLength {
		return false
	}
	return !containsControlRune(peerID)
}

func containsControlRune(s string) bool {
	for _, r := range s {
		if unicode.IsControl(r) {
			return true
		}
	}
	return false
}

func (s *SignalingServer) createRoom(peerID string, conn *wsConn) (string, string, string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.createRoomLocked(peerID, "", "", conn)
}

// createRoomLocked is createRoom for a caller that holds s.mu.
//
// Rooms live in memory, so a restart, or a moment with nobody connected, ends them. A host that comes back asks
// for its old code and shows the token it was given with it, and gets the room under that code again when the
// code is free. The guests, who only know the code, can then find it.
func (s *SignalingServer) createRoomLocked(peerID, wantedCode, wantedToken string, conn *wsConn) (string, string, string) {
	now := s.nowFunc()
	if s.maxRooms > 0 && len(s.rooms) >= s.maxRooms {
		for code, rm := range s.rooms {
			if now.Sub(rm.lastActive) > s.roomTTL {
				for _, c := range rm.peers {
					_ = c.Close()
				}
				delete(s.rooms, code)
			}
		}
		if len(s.rooms) >= s.maxRooms {
			return "", "", "server at capacity (try again shortly)"
		}
	}
	wantedCode = strings.ToUpper(strings.TrimSpace(wantedCode))
	wantedToken = strings.TrimSpace(wantedToken)
	if isValidRoomCode(wantedCode) && isValidHostToken(wantedToken) {
		if _, exists := s.rooms[wantedCode]; !exists {
			s.rooms[wantedCode] = &room{
				code:       wantedCode,
				hostID:     peerID,
				hostToken:  wantedToken,
				peers:      map[string]*wsConn{peerID: conn},
				lastActive: now,
			}
			return wantedCode, wantedToken, ""
		}
	}
	hostToken, err := generateHostToken()
	if err != nil {
		return "", "", "entropy source unavailable"
	}
	for attempt := 0; attempt < 32; attempt++ {
		code, err := generateRoomCode()
		if err != nil {
			return "", "", "entropy source unavailable"
		}
		if _, exists := s.rooms[code]; !exists {
			s.rooms[code] = &room{
				code:       code,
				hostID:     peerID,
				hostToken:  hostToken,
				peers:      map[string]*wsConn{peerID: conn},
				lastActive: now,
			}
			return code, hostToken, ""
		}
	}
	return "", "", "could not allocate room code"
}

// hostElsewhereError tells a connection that its host seat moved to a newer one, so it must not try to come back.
const hostElsewhereError = "host connected from another page"

// provesHost reports whether peerID is the room's host and token is the secret only that host was given.
func (rm *room) provesHost(peerID, token string) bool {
	provided := strings.TrimSpace(token)
	return rm.hostID != "" && peerID == rm.hostID && provided != "" &&
		subtle.ConstantTimeCompare([]byte(provided), []byte(rm.hostToken)) == 1
}

// isValidHostToken accepts what generateHostToken makes: 32 bytes in hex.
func isValidHostToken(token string) bool {
	raw, err := hex.DecodeString(token)
	return err == nil && len(raw) == 32
}

func isValidRoomCode(code string) bool {
	if len(code) != 6 {
		return false
	}
	for i := 0; i < len(code); i++ {
		c := code[i]
		if !((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
			return false
		}
	}
	return true
}

func (s *SignalingServer) joinRoom(code, peerID, hostToken string, conn *wsConn) ([]string, []*wsConn, string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	peers, _, others, errMsg := s.joinRoomLocked(code, peerID, hostToken, conn)
	return peers, others, errMsg
}

// joinRoomLocked is joinRoom for a caller that holds s.mu.
func (s *SignalingServer) joinRoomLocked(code, peerID, hostToken string, conn *wsConn) ([]string, string, []*wsConn, string) {
	rm, exists := s.rooms[code]
	if !exists {
		return nil, "", nil, "room not found"
	}
	if s.nowFunc().Sub(rm.lastActive) > s.roomTTL {
		for _, c := range rm.peers {
			_ = c.Close()
		}
		delete(s.rooms, code)
		return nil, "", nil, "room expired"
	}
	// Prevent hijacking an already-active peerId in the room
	_, rejoin := rm.peers[peerID]
	if existing, already := rm.peers[peerID]; already {
		if existing != conn {
			if !rm.provesHost(peerID, hostToken) {
				return nil, "", nil, "peerId already active in room"
			}
			// The host is back before its old connection was noticed to be dead. The new one takes its place,
			// and the others hear that the host left and joined, so that they agree on keys again.
			s.enqueueLocked(existing, SignalEnvelope{Type: "error", Room: code, Error: hostElsewhereError})
			s.removePeerLocked(code, peerID, existing)
			go func() {
				// Writing to a dead connection can block until it times out, so not under s.mu.
				s.flush(existing)
				_ = existing.Close()
			}()
			if _, open := s.rooms[code]; !open {
				s.rooms[code] = rm // removePeerLocked drops a room that nobody is left in
			}
			rejoin = false
		}
	} else {
		// Reclaiming a vacated host slot requires the original creator's secret hostToken
		if rm.hostID != "" && peerID == rm.hostID {
			if !rm.provesHost(peerID, hostToken) {
				return nil, "", nil, "host reclaim requires valid hostToken"
			}
		}
		if len(rm.peers) >= MaxPeersPerRoom {
			return nil, "", nil, "room full (max 4 peers)"
		}
	}

	others := make([]*wsConn, 0, len(rm.peers))
	for id, c := range rm.peers {
		if id != peerID {
			others = append(others, c)
			if !rejoin {
				// Queued now, under s.mu, so it lands after any earlier peer_left for this peer ID.
				s.enqueueLocked(c, SignalEnvelope{Type: "peer_joined", Room: code, PeerID: peerID})
			}
		}
	}
	rm.peers[peerID] = conn
	rm.lastActive = s.nowFunc()

	peerIDs := make([]string, 0, len(rm.peers))
	for id := range rm.peers {
		peerIDs = append(peerIDs, id)
	}
	return peerIDs, rm.hostID, others, ""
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
	// Relayed messages share the membership queue, so a peer's messages never overtake its peer_joined.
	for _, dest := range targets {
		s.enqueueLocked(dest, env)
	}
	s.mu.Unlock()

	for _, dest := range targets {
		s.flush(dest)
	}
}

func (s *SignalingServer) removePeer(code, peerID string, conn *wsConn) {
	s.mu.Lock()
	remaining := s.removePeerLocked(code, peerID, conn)
	s.mu.Unlock()

	for _, c := range remaining {
		s.flush(c)
	}
}

// removePeerLocked drops the membership with s.mu held and returns the connections to flush afterwards.
func (s *SignalingServer) removePeerLocked(code, peerID string, conn *wsConn) []*wsConn {
	rm, exists := s.rooms[code]
	if !exists {
		return nil
	}
	if current, ok := rm.peers[peerID]; !ok || current != conn {
		return nil // A newer connection has taken this peer's place, so nobody left
	}
	delete(rm.peers, peerID)
	remaining := make([]*wsConn, 0, len(rm.peers))
	for _, c := range rm.peers {
		remaining = append(remaining, c)
		// Queued under s.mu: a replacement's peer_joined (queued by a later join) always follows it.
		s.enqueueLocked(c, SignalEnvelope{Type: "peer_left", Room: code, PeerID: peerID})
	}
	if len(rm.peers) == 0 {
		delete(s.rooms, code)
	}
	return remaining
}

// maxOutboxFrames bounds a connection's queued notifications; a client that falls this far behind
// is disconnected rather than buffered without limit.
const maxOutboxFrames = 256

// enqueueLocked queues env for conn. Call it with s.mu held, so each connection's queue follows the
// order in which rooms changed; write the queue with flush after releasing s.mu.
func (s *SignalingServer) enqueueLocked(conn *wsConn, env SignalEnvelope) {
	data, err := json.Marshal(env)
	if err != nil {
		return
	}
	conn.out.mu.Lock()
	overflow := len(conn.out.queue) >= maxOutboxFrames
	if !overflow {
		conn.out.queue = append(conn.out.queue, data)
	}
	conn.out.mu.Unlock()
	if overflow {
		_ = conn.Close()
	}
}

// flush writes conn's queued notifications in order. Only one goroutine drains a queue at a time;
// a caller that finds it already draining leaves the new frames to that goroutine.
func (s *SignalingServer) flush(conn *wsConn) {
	conn.out.mu.Lock()
	if conn.out.draining {
		conn.out.mu.Unlock()
		return
	}
	conn.out.draining = true
	for len(conn.out.queue) > 0 {
		data := conn.out.queue[0]
		conn.out.queue[0] = nil
		conn.out.queue = conn.out.queue[1:]
		conn.out.mu.Unlock()
		err := conn.WriteText(data)
		conn.out.mu.Lock()
		if err != nil {
			conn.out.queue = nil
			conn.out.draining = false
			conn.out.mu.Unlock()
			_ = conn.Close()
			return
		}
	}
	conn.out.draining = false
	conn.out.mu.Unlock()
}

func (s *SignalingServer) sendEnvelope(conn *wsConn, env SignalEnvelope) error {
	data, err := json.Marshal(env)
	if err != nil {
		return err
	}
	return conn.WriteText(data)
}

func (s *SignalingServer) sendEnvelopeLocked(conn *wsConn, env SignalEnvelope) error {
	data, err := json.Marshal(env)
	if err != nil {
		return err
	}
	return conn.WriteTextLocked(data)
}

func generateRoomCode() (string, error) {
	b := make([]byte, 6)
	max := big.NewInt(int64(len(roomCodeChars)))
	for i := range b {
		n, err := rand.Int(rand.Reader, max)
		if err != nil {
			return "", errors.New("failed to generate random room code")
		}
		b[i] = roomCodeChars[n.Int64()]
	}
	return string(b), nil
}

func generateHostToken() (string, error) {
	b := make([]byte, 32)
	if _, err := rand.Read(b); err != nil {
		return "", errors.New("failed to generate host token")
	}
	return hex.EncodeToString(b), nil
}
