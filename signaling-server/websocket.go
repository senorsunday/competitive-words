package main

import (
	"bufio"
	"crypto/rand"
	"crypto/sha1"
	"encoding/base64"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

// Minimal, strict RFC 6455 WebSocket implementation using Go standard library only
// so the signaling server builds with zero third-party module dependencies.

const (
	wsMagicGUID             = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
	opContinuationFrame     = 0x0
	opTextFrame             = 0x1
	opCloseFrame            = 0x8
	opPingFrame             = 0x9
	opPongFrame             = 0xA
	maxControlPayloadBytes  = 125
	maxControlFramesPerWin  = 16
	controlFrameWindow      = 10 * time.Second
	defaultReadTimeout      = 5 * time.Minute
	defaultPingInterval     = 25 * time.Second
	defaultWriteTimeout     = 10 * time.Second
)

var (
	ErrPayloadTooLarge = errors.New("websocket payload exceeds max size")
	ErrClosed          = errors.New("websocket connection closed")
	ErrUnmaskedFrame   = errors.New("client websocket frame must be masked")
	ErrProtocolError   = errors.New("websocket protocol error")
)

type wsConn struct {
	conn     net.Conn
	br       *bufio.Reader
	bw       *bufio.Writer
	writeMu  sync.Mutex
	isClient bool
	out      outbox
	// upgraded is set, under writeMu, once the server has sent HTTP 101. Before that the
	// peer has not switched protocols, so a WebSocket close frame must not be written.
	upgraded bool
}

// outbox holds room notifications (peer_joined, peer_left, relayed messages) for one connection in
// the order the room changed. They are queued while the server lock is held and written after it
// is released, so a slow client never holds the lock and never sees events out of order.
type outbox struct {
	mu       sync.Mutex
	queue    [][]byte
	draining bool
}

// upgradeWebSocket completes the handshake. When track is set, the hijacked socket is handed to it
// before the 101 response is written, so a concurrent shutdown can always find and close it; track
// returning false (shutdown already started) closes it. If the handshake then fails, untrack is called.
func upgradeWebSocket(w http.ResponseWriter, r *http.Request, track func(*wsConn) bool, untrack func(*wsConn)) (*wsConn, error) {
	if r.Method != http.MethodGet {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return nil, errors.New("method not allowed")
	}
	// Native mobile clients omit Origin; browser clients are permitted only from allowlisted web origins.
	if origin := strings.TrimSpace(r.Header.Get("Origin")); origin != "" && !isAllowedBrowserOrigin(origin) {
		http.Error(w, "origin header not allowed", http.StatusForbidden)
		return nil, errors.New("disallowed browser Origin header")
	}
	if !strings.EqualFold(r.Header.Get("Upgrade"), "websocket") {
		http.Error(w, "expected Upgrade: websocket", http.StatusBadRequest)
		return nil, errors.New("missing websocket upgrade header")
	}
	if !headerHasToken(r.Header, "Connection", "upgrade") {
		http.Error(w, "expected Connection: Upgrade", http.StatusBadRequest)
		return nil, errors.New("missing Connection: Upgrade")
	}
	// RFC 6455 §4.2.1: the version must be 13.
	if ver := strings.TrimSpace(r.Header.Get("Sec-WebSocket-Version")); ver != "13" {
		w.Header().Set("Sec-WebSocket-Version", "13")
		http.Error(w, "unsupported Sec-WebSocket-Version", http.StatusUpgradeRequired)
		return nil, errors.New("unsupported Sec-WebSocket-Version")
	}
	// The key must be base64 of exactly 16 bytes.
	key := strings.TrimSpace(r.Header.Get("Sec-WebSocket-Key"))
	if decoded, err := base64.StdEncoding.DecodeString(key); err != nil || len(decoded) != 16 {
		http.Error(w, "invalid Sec-WebSocket-Key", http.StatusBadRequest)
		return nil, errors.New("invalid Sec-WebSocket-Key")
	}
	hj, ok := w.(http.Hijacker)
	if !ok {
		http.Error(w, "hijacking unsupported", http.StatusInternalServerError)
		return nil, errors.New("response writer does not support hijacking")
	}
	netConn, rw, err := hj.Hijack()
	if err != nil {
		return nil, err
	}
	// Clear any HTTP server ReadTimeout inherited prior to Hijack().
	_ = netConn.SetReadDeadline(time.Time{})
	ws := &wsConn{conn: netConn, br: rw.Reader, bw: rw.Writer, isClient: false}
	if track != nil && !track(ws) {
		_ = netConn.Close()
		return nil, errors.New("server shutting down")
	}
	fail := func(err error) (*wsConn, error) {
		_ = netConn.Close()
		if track != nil && untrack != nil {
			untrack(ws)
		}
		return nil, err
	}

	accept := computeAcceptKey(key)
	resp := fmt.Sprintf(
		"HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: %s\r\n\r\n",
		accept,
	)
	// Hold writeMu so a concurrent shutdown either sees the finished upgrade and sends a close
	// frame, or sees it unfinished and closes the socket without one.
	ws.writeMu.Lock()
	_ = netConn.SetWriteDeadline(time.Now().Add(defaultWriteTimeout))
	_, err = rw.WriteString(resp)
	if err == nil {
		err = rw.Flush()
	}
	_ = netConn.SetWriteDeadline(time.Time{})
	if err == nil {
		ws.upgraded = true
	}
	ws.writeMu.Unlock()
	if err != nil {
		return fail(err)
	}
	return ws, nil
}

func dialWebSocket(addr, path string) (*wsConn, error) {
	conn, err := net.DialTimeout("tcp", addr, 5*time.Second)
	if err != nil {
		return nil, err
	}
	keyBytes := make([]byte, 16)
	_, _ = rand.Read(keyBytes)
	key := base64.StdEncoding.EncodeToString(keyBytes)
	req := fmt.Sprintf(
		"GET %s HTTP/1.1\r\nHost: %s\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\n\r\n",
		path, addr, key,
	)
	if _, err := io.WriteString(conn, req); err != nil {
		_ = conn.Close()
		return nil, err
	}
	br := bufio.NewReader(conn)
	statusLine, err := br.ReadString('\n')
	if err != nil || !strings.Contains(statusLine, "101") {
		_ = conn.Close()
		return nil, fmt.Errorf("websocket handshake failed: %q (%v)", statusLine, err)
	}
	for {
		line, err := br.ReadString('\n')
		if err != nil {
			_ = conn.Close()
			return nil, err
		}
		if line == "\r\n" || line == "\n" {
			break
		}
	}
	return &wsConn{conn: conn, br: br, bw: bufio.NewWriter(conn), isClient: true}, nil
}

func computeAcceptKey(key string) string {
	h := sha1.Sum([]byte(key + wsMagicGUID))
	return base64.StdEncoding.EncodeToString(h[:])
}

func (c *wsConn) ReadText(maxBytes int64) ([]byte, error) {
	return c.ReadTextWithOptions(maxBytes, defaultReadTimeout, true)
}

func (c *wsConn) ReadTextWithTimeout(maxBytes int64, timeout time.Duration) ([]byte, error) {
	return c.ReadTextWithOptions(maxBytes, timeout, true)
}

const maxFragmentsPerMessage = 64

func (c *wsConn) ReadTextWithOptions(maxBytes int64, timeout time.Duration, allowControlKeepalive bool) ([]byte, error) {
	if timeout > 0 {
		_ = c.conn.SetReadDeadline(time.Now().Add(timeout))
	} else {
		_ = c.conn.SetReadDeadline(time.Time{})
	}
	controlCount := 0
	controlWindowStart := time.Now()
	inFragment := false
	fragmentCount := 0
	var fragBuf []byte
	for {
		header := make([]byte, 2)
		if _, err := io.ReadFull(c.br, header); err != nil {
			return nil, err
		}
		fin := (header[0] & 0x80) != 0
		rsv := header[0] & 0x70
		opcode := header[0] & 0x0F
		masked := (header[1] & 0x80) != 0
		length := int64(header[1] & 0x7F)

		if rsv != 0 {
			return nil, ErrProtocolError
		}
		if !c.isClient && !masked {
			return nil, ErrUnmaskedFrame
		}

		isControl := (opcode & 0x08) != 0
		if isControl && (!fin || length > maxControlPayloadBytes) {
			return nil, ErrProtocolError
		}

		switch length {
		case 126:
			ext := make([]byte, 2)
			if _, err := io.ReadFull(c.br, ext); err != nil {
				return nil, err
			}
			length = int64(binary.BigEndian.Uint16(ext))
		case 127:
			ext := make([]byte, 8)
			if _, err := io.ReadFull(c.br, ext); err != nil {
				return nil, err
			}
			length = int64(binary.BigEndian.Uint64(ext))
		}

		if length < 0 || length > maxBytes {
			return nil, ErrPayloadTooLarge
		}
		if opcode == opContinuationFrame && int64(len(fragBuf))+length > maxBytes {
			return nil, ErrPayloadTooLarge
		}

		var maskKey [4]byte
		if masked {
			if _, err := io.ReadFull(c.br, maskKey[:]); err != nil {
				return nil, err
			}
		}

		payload := make([]byte, length)
		if _, err := io.ReadFull(c.br, payload); err != nil {
			return nil, err
		}
		if masked {
			for i := range payload {
				payload[i] ^= maskKey[i%4]
			}
		}

		switch opcode {
		case opTextFrame:
			if inFragment {
				return nil, ErrProtocolError
			}
			if fin {
				if !utf8.Valid(payload) {
					return nil, ErrProtocolError
				}
				return payload, nil
			}
			inFragment = true
			fragmentCount = 1
			fragBuf = append(fragBuf[:0], payload...)
		case opContinuationFrame:
			if !inFragment {
				return nil, ErrProtocolError
			}
			fragmentCount++
			if fragmentCount > maxFragmentsPerMessage {
				return nil, ErrProtocolError
			}
			fragBuf = append(fragBuf, payload...)
			if fin {
				// RFC 6455 §8.1: validate the complete message, so characters split across fragments stay valid.
				if !utf8.Valid(fragBuf) {
					return nil, ErrProtocolError
				}
				return fragBuf, nil
			}
		case opPingFrame:
			now := time.Now()
			if now.Sub(controlWindowStart) >= controlFrameWindow {
				controlWindowStart = now
				controlCount = 0
			}
			controlCount++
			if controlCount > maxControlFramesPerWin {
				return nil, ErrProtocolError
			}
			if allowControlKeepalive && !inFragment && timeout > 0 {
				_ = c.conn.SetReadDeadline(now.Add(timeout))
			}
			_ = c.writeFrame(opPongFrame, payload)
		case opPongFrame:
			now := time.Now()
			if now.Sub(controlWindowStart) >= controlFrameWindow {
				controlWindowStart = now
				controlCount = 0
			}
			controlCount++
			if controlCount > maxControlFramesPerWin {
				return nil, ErrProtocolError
			}
			if allowControlKeepalive && !inFragment && timeout > 0 {
				_ = c.conn.SetReadDeadline(now.Add(timeout))
			}
			continue
		case opCloseFrame:
			_ = c.writeFrame(opCloseFrame, nil)
			return nil, ErrClosed
		default:
			return nil, ErrProtocolError
		}
	}
}

func (c *wsConn) WriteText(payload []byte) error {
	return c.writeFrame(opTextFrame, payload)
}

// WriteTextLocked writes a text frame assuming the caller already holds c.writeMu.
func (c *wsConn) WriteTextLocked(payload []byte) error {
	return c.writeFrameLocked(opTextFrame, payload)
}

func (c *wsConn) writeFrame(opcode byte, payload []byte) error {
	c.writeMu.Lock()
	defer c.writeMu.Unlock()
	return c.writeFrameLocked(opcode, payload)
}

func (c *wsConn) writeFrameLocked(opcode byte, payload []byte) error {
	_ = c.conn.SetWriteDeadline(time.Now().Add(defaultWriteTimeout))
	defer func() { _ = c.conn.SetWriteDeadline(time.Time{}) }()

	finAndOp := byte(0x80) | (opcode & 0x0F)
	if err := c.bw.WriteByte(finAndOp); err != nil {
		return err
	}

	maskBit := byte(0)
	if c.isClient {
		maskBit = 0x80
	}
	n := len(payload)
	switch {
	case n < 126:
		if err := c.bw.WriteByte(maskBit | byte(n)); err != nil {
			return err
		}
	case n <= 65535:
		if err := c.bw.WriteByte(maskBit | 126); err != nil {
			return err
		}
		var ext [2]byte
		binary.BigEndian.PutUint16(ext[:], uint16(n))
		if _, err := c.bw.Write(ext[:]); err != nil {
			return err
		}
	default:
		if err := c.bw.WriteByte(maskBit | 127); err != nil {
			return err
		}
		var ext [8]byte
		binary.BigEndian.PutUint64(ext[:], uint64(n))
		if _, err := c.bw.Write(ext[:]); err != nil {
			return err
		}
	}

	if c.isClient {
		var maskKey [4]byte
		_, _ = rand.Read(maskKey[:])
		if _, err := c.bw.Write(maskKey[:]); err != nil {
			return err
		}
		masked := make([]byte, n)
		for i := range payload {
			masked[i] = payload[i] ^ maskKey[i%4]
		}
		if _, err := c.bw.Write(masked); err != nil {
			return err
		}
	} else if n > 0 {
		if _, err := c.bw.Write(payload); err != nil {
			return err
		}
	}
	return c.bw.Flush()
}

func (c *wsConn) Close() error {
	return c.conn.Close()
}

// headerHasToken reports whether a comma-separated header (e.g. Connection) lists token, case-insensitively.
func headerHasToken(h http.Header, name, token string) bool {
	for _, value := range h.Values(name) {
		for _, part := range strings.Split(value, ",") {
			if strings.EqualFold(strings.TrimSpace(part), token) {
				return true
			}
		}
	}
	return false
}

// isAllowedBrowserOrigin permits WebSocket upgrades from the official GitHub Pages Wasm host,
// local/LAN development or phone-hosted servers (loopback, RFC1918/private/link-local IPs, .local mDNS),
// or explicitly configured ALLOWED_ORIGINS entries.
func isAllowedBrowserOrigin(rawOrigin string) bool {
	u, err := url.Parse(strings.TrimSpace(rawOrigin))
	if err != nil || u.Scheme == "" || u.Host == "" {
		return false
	}
	scheme := strings.ToLower(u.Scheme)
	host := strings.ToLower(u.Hostname())
	normalized := scheme + "://" + strings.ToLower(u.Host)

	if scheme == "https" && host == "senorsunday.github.io" {
		return true
	}
	if scheme == "http" || scheme == "https" {
		if host == "localhost" || host == "127.0.0.1" || host == "::1" {
			return true
		}
		if ip := net.ParseIP(host); ip != nil && (ip.IsPrivate() || ip.IsLoopback() || ip.IsLinkLocalUnicast()) {
			return true
		}
		if isLocalMDNSHost(host) {
			return true
		}
	}
	if extra := strings.TrimSpace(os.Getenv("ALLOWED_ORIGINS")); extra != "" {
		for _, item := range strings.Split(extra, ",") {
			candidate := strings.TrimRight(strings.ToLower(strings.TrimSpace(item)), "/")
			if candidate != "" && candidate == normalized {
				return true
			}
		}
	}
	return false
}

func isLocalMDNSHost(host string) bool {
	if !strings.HasSuffix(host, ".local") || len(host) <= len(".local") {
		return false
	}
	if strings.HasPrefix(host, ".") || strings.Contains(host, "..") {
		return false
	}
	label := strings.TrimSuffix(host, ".local")
	for _, part := range strings.Split(label, ".") {
		if part == "" || strings.HasPrefix(part, "-") || strings.HasSuffix(part, "-") {
			return false
		}
		for i := 0; i < len(part); i++ {
			c := part[i]
			if !((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-') {
				return false
			}
		}
	}
	return true
}
