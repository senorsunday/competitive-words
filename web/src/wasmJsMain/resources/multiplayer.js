/**
 * Browser Host-Authoritative Multiplayer Client for Competitive Words (Kotlin/Wasm).
 *
 * Supports three browser transports over the same host-authoritative game protocol:
 * 1. Online Room (WebSocket Relay): connects to the Competitive Words signaling/relay
 *    server using the SignalEnvelope protocol (`create_room`, `join_room`, `relay`,
 *    `room_created`, `room_joined`, `peer_joined`, `peer_left`, `error`).
 * 2. Direct P2P (Zero-Server WebRTC DataChannel): serverless peer-to-peer rooms using
 *    compact `CWW1:` offer/reply handshake codes over DTLS-encrypted RTCDataChannels.
 * 3. Local Tabs (Same-Browser BroadcastChannel): zero-setup multi-tab hosting in one
 *    browser using `?localroom=` invite links.
 *
 * Security & Fair-Play Guarantees:
 * - Host runs the authoritative Kotlin/Wasm engine and strictly maps `peerId -> seatIndex`.
 * - Each remote human guest receives ONLY `getStateForSeat(theirSeatIndex)`, so opponent
 *   racks and held items are never transmitted over the wire.
 * - Optional ECDH P-256 + AES-256-GCM end-to-end encryption protects relayed payloads
 *   whenever Web Crypto (`crypto.subtle`) is available, alongside WebRTC DTLS.
 */
(function (root) {
  'use strict';

  const DEFAULT_RELAY_URL = 'wss://competitive-words-signaling.fly.dev/ws';

  // The relay drops a socket that sends nothing for 5 minutes, and page scripts can't send WebSocket pings.
  const RELAY_KEEPALIVE_MS = 60000;
  // Addressed to nobody, so the relay counts the message as activity and delivers it to no one.
  const RELAY_KEEPALIVE_TARGET = 'cw-keepalive';

  const HOST_WELCOME_TIMEOUT_MS = 5000;

  const TRANSPORT_MODES = {
    RELAY: 'RELAY',
    WEBRTC: 'WEBRTC',
    LOCAL_TAB: 'LOCAL_TAB'
  };

  const DEFAULT_ICE_SERVERS = [
    { urls: 'stun:stun.l.google.com:19302' },
    { urls: 'stun:stun1.l.google.com:19302' }
  ];

  const ROOM_CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';

  let MULTIPLAYER_MODES = [
    'STANDARD',
    'SHIFTY',
    'ITEM_MODE',
    'FREE_FOR_ALL',
    'GROWING_COOPERATIVE',
    'GROWING_COMPETITIVE',
    'TERRITORY',
    'DRAFT',
    'BOMB_SQUARES',
    'COOP_CROSSWORD',
    'KING_OF_THE_HILL',
    'THEME_MODE'
  ];

  function normalizeGameMode(raw) {
    return String(raw || '').trim().toUpperCase() || 'STANDARD';
  }

  function randomBytes(length) {
    const bytes = new Uint8Array(length);
    if (typeof crypto !== 'undefined' && typeof crypto.getRandomValues === 'function') {
      crypto.getRandomValues(bytes);
    } else {
      for (let i = 0; i < bytes.length; i++) bytes[i] = Math.floor(Math.random() * 256);
    }
    return bytes;
  }

  function randomId(prefix) {
    const bytes = randomBytes(8);
    const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
    return `${prefix}-${hex}`;
  }

  function generateRoomCode(length = 6) {
    const bytes = randomBytes(length);
    let out = '';
    for (let i = 0; i < length; i++) {
      out += ROOM_CODE_ALPHABET[bytes[i] % ROOM_CODE_ALPHABET.length];
    }
    return out;
  }

  function bytesToBase64(bytes) {
    let bin = '';
    for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
    if (typeof btoa === 'function') return btoa(bin);
    return Buffer.from(bytes).toString('base64');
  }

  function base64ToBytes(b64) {
    if (typeof atob === 'function') {
      const bin = atob(b64);
      const out = new Uint8Array(bin.length);
      for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
      return out;
    }
    return new Uint8Array(Buffer.from(b64, 'base64'));
  }

  function bytesToBase64Url(bytes) {
    return bytesToBase64(bytes).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  }

  function base64UrlToBytes(str) {
    const clean = String(str || '').replace(/\s+/g, '').replace(/-/g, '+').replace(/_/g, '/');
    const pad = clean.length % 4 === 0 ? '' : '='.repeat(4 - (clean.length % 4));
    return base64ToBytes(clean + pad);
  }

  async function deflateRawBytes(rawBytes) {
    if (typeof CompressionStream === 'function') {
      const cs = new CompressionStream('deflate-raw');
      const writer = cs.writable.getWriter();
      writer.write(rawBytes);
      writer.close();
      const chunks = [];
      const reader = cs.readable.getReader();
      let total = 0;
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        chunks.push(value);
        total += value.byteLength;
      }
      const out = new Uint8Array(total);
      let offset = 0;
      for (const c of chunks) {
        out.set(c, offset);
        offset += c.byteLength;
      }
      return out;
    }
    return null;
  }

  async function inflateRawBytes(compressedBytes) {
    if (typeof DecompressionStream === 'function') {
      const ds = new DecompressionStream('deflate-raw');
      const writer = ds.writable.getWriter();
      writer.write(compressedBytes);
      writer.close();
      const chunks = [];
      const reader = ds.readable.getReader();
      let total = 0;
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        chunks.push(value);
        total += value.byteLength;
      }
      const out = new Uint8Array(total);
      let offset = 0;
      for (const c of chunks) {
        out.set(c, offset);
        offset += c.byteLength;
      }
      return out;
    }
    throw new Error('This browser does not support compressed WebRTC invite codes.');
  }

  async function encodeSignalToken(payloadObj) {
    const jsonBytes = new TextEncoder().encode(JSON.stringify(payloadObj));
    try {
      const compressed = await deflateRawBytes(jsonBytes);
      if (compressed && compressed.byteLength > 0) {
        return `CWW1:${bytesToBase64Url(compressed)}`;
      }
    } catch {
      // Fall back to uncompressed CWW0 token
    }
    return `CWW0:${bytesToBase64Url(jsonBytes)}`;
  }

  async function decodeSignalToken(rawToken) {
    const trimmed = String(rawToken || '').trim().replace(/\s+/g, '');
    if (!trimmed) {
      throw new Error('Paste a valid CWW1: invite or reply code.');
    }
    let jsonText = '';
    try {
      if (trimmed.startsWith('CWW1:')) {
        const compressed = base64UrlToBytes(trimmed.slice(5));
        const raw = await inflateRawBytes(compressed);
        jsonText = new TextDecoder().decode(raw);
      } else if (trimmed.startsWith('CWW0:')) {
        const raw = base64UrlToBytes(trimmed.slice(5));
        jsonText = new TextDecoder().decode(raw);
      } else {
        throw new Error('Unrecognized code prefix');
      }
    } catch (err) {
      throw new Error(`Invalid direct P2P code: ${err?.message || 'could not decode token'}`);
    }
    let parsed;
    try {
      parsed = JSON.parse(jsonText);
    } catch {
      throw new Error('Invalid direct P2P code: malformed payload.');
    }
    if (!parsed || typeof parsed !== 'object' || parsed.v !== 1 || !parsed.kind || !parsed.sdp || !parsed.peerId) {
      throw new Error('Invalid direct P2P code: missing required WebRTC session fields.');
    }
    return parsed;
  }

  function waitForIceGatheringComplete(pc, timeoutMs = 4500) {
    if (!pc || pc.iceGatheringState === 'complete') {
      return Promise.resolve();
    }
    return new Promise((resolve) => {
      let settled = false;
      const done = () => {
        if (settled) return;
        settled = true;
        clearTimeout(timer);
        if (typeof pc.removeEventListener === 'function') {
          pc.removeEventListener('icegatheringstatechange', onState);
          pc.removeEventListener('icecandidate', onCand);
        }
        resolve();
      };
      const onState = () => {
        if (pc.iceGatheringState === 'complete') done();
      };
      const onCand = (ev) => {
        if (!ev || ev.candidate === null) done();
      };
      const timer = setTimeout(done, Math.max(250, timeoutMs));
      if (typeof pc.addEventListener === 'function') {
        pc.addEventListener('icegatheringstatechange', onState);
        pc.addEventListener('icecandidate', onCand);
      } else {
        const prevState = pc.onicegatheringstatechange;
        const prevCand = pc.onicecandidate;
        pc.onicegatheringstatechange = (...args) => {
          if (prevState) prevState(...args);
          onState();
        };
        pc.onicecandidate = (ev) => {
          if (prevCand) prevCand(ev);
          onCand(ev);
        };
      }
    });
  }

  // Waits between tries to get back into a room. The last one repeats, so a player has about ten minutes.
  const RECONNECT_DELAYS_MS = [0, 1000, 2000, 4000, 8000, 10000];
  const MAX_RECONNECT_TRIES = 60;
  const REJOIN_TIMEOUT_MS = 8000;
  const HOST_AWAY_LOBBY_MS = 120000;
  // The relay's word for: this seat now belongs to another page of the same host.
  const HOST_ELSEWHERE_ERROR = 'host connected from another page';

  function subtleCrypto() {
    if (typeof crypto !== 'undefined' && crypto && crypto.subtle) return crypto.subtle;
    return null;
  }

  class CwMultiplayerManager {
    constructor(options = {}) {
      this.webSocketFactory = options.webSocketFactory || ((url) => new WebSocket(url));
      this.rtcPeerConnectionFactory = options.rtcPeerConnectionFactory || ((cfg) => {
        if (typeof RTCPeerConnection !== 'function') {
          throw new Error('WebRTC (RTCPeerConnection) is not supported in this browser.');
        }
        return new RTCPeerConnection(cfg);
      });
      this.broadcastChannelFactory = options.broadcastChannelFactory || ((name) => {
        if (typeof BroadcastChannel !== 'function') {
          throw new Error('BroadcastChannel is not supported in this browser.');
        }
        return new BroadcastChannel(name);
      });
      this.iceServers = Array.isArray(options.iceServers) ? options.iceServers : DEFAULT_ICE_SERVERS;
      this.iceGatherTimeoutMs = typeof options.iceGatherTimeoutMs === 'number' ? options.iceGatherTimeoutMs : 4500;
      this.enableEncryption = options.enableEncryption !== false;
      this.relayKeepaliveMs = typeof options.relayKeepaliveMs === 'number' ? options.relayKeepaliveMs : RELAY_KEEPALIVE_MS;
      this.reconnectDelaysMs = options.reconnectDelaysMs || RECONNECT_DELAYS_MS;
      this.rejoinTimeoutMs = options.rejoinTimeoutMs || REJOIN_TIMEOUT_MS;
      this.hostAwayLobbyMs = options.hostAwayLobbyMs || HOST_AWAY_LOBBY_MS;
      // Remembers a guest's seat token per room, so a page reload can still take the seat back.
      this.seatTokenStore = options.seatTokenStore || new Map();
      this.callbacks = {
        onStatusChange: options.onStatusChange || (() => {}),
        onLobbyUpdate: options.onLobbyUpdate || (() => {}),
        onMatchStarted: options.onMatchStarted || (() => {}),
        onBackToLobby: options.onBackToLobby || (() => {}),
        onStateSync: options.onStateSync || (() => {}),
        onHostSeatAction: options.onHostSeatAction || (async () => ({ ok: false, error: 'Host handler not configured' })),
        onHostGetSeatState: options.onHostGetSeatState || (() => null),
        onHostStartMatch: options.onHostStartMatch || (async () => ({ ok: false, error: 'Host start handler not configured' })),
        onChat: options.onChat || (() => {}),
        onReaction: options.onReaction || (() => {}),
        onError: options.onError || (() => {})
      };
      this._connectSeq = 0;
      this._activeAttempt = null;
      this.resetState();
    }

    resetState() {
      this.ws = null;
      this.transportMode = TRANSPORT_MODES.RELAY; // RELAY | WEBRTC | LOCAL_TAB
      this.status = 'DISCONNECTED'; // DISCONNECTED | CONNECTING | LOBBY | IN_MATCH
      this.role = null; // 'HOST' | 'GUEST'
      this.relayUrl = DEFAULT_RELAY_URL;
      this.roomCode = null;
      this.hostToken = null;
      this.peerId = randomId('web');
      this.hostPeerId = null;
      this.displayName = 'You';
      this.mySeatIndex = 0;
      this.matchConfig = {
        gameMode: 'STANDARD',
        preset: 'STANDARD',
        language: 'en',
        aiLevel: 5,
        aiStyle: 'BALANCED',
        themeCategory: 'FOODS',
        coopTarget: 400,
        hardModeDecay: false,
        decayStyle: 'NONE',
        boardSize: 11
      };
      this.maxPlayers = 4;
      this.aiFillCount = 0;
      // Host roster: [{ peerId, displayName, ready, connected }]
      this.humanPeers = [];
      // Assigned seats during match: [{ seatIndex, peerId, displayName, kind, aiTier, aiStyle }]
      this.matchSeats = [];
      // Guest view of lobby
      this.lobbySnapshot = null;
      this.guestReady = false;
      this.chatLog = [];

      // Optional E2E encryption state
      this.ecdhKeyPair = null;
      this.publicKeyJwk = null;
      this.peerKeys = new Map(); // peerId -> { aesKey, safetyCode }
      this.protectedPeers = new Set(); // peerIds that have negotiated E2E keys (fail closed)
      this.inboundQueues = new Map(); // peerId -> Promise; decrypts and handles each peer's messages in order
      this.safetyCode = null;
      this.hostWelcome = null; // Guest only: { promise, arrived } while the host's reply to our hello is due

      // Direct P2P WebRTC state
      this.rtcPeers = new Map(); // peerId -> { pc, dc, slotKey }
      this.pendingOffers = new Map(); // slotKey -> { slotKey, pc, dc, inviteCode, createdAt }
      this.guestRtc = null; // { pc, dc, hostPeerId, replyCode }
      this.activeInviteCode = '';
      this.activeReplyCode = '';

      // Same-browser Local Tab (BroadcastChannel) state
      this.localChannel = null;
      this.localJoinTimer = null;
      this.keepaliveTimer = null;

      // Coming back after a dropped connection (relay rooms only)
      this.reconnecting = false; // This player's own connection is down and being restored
      this.reconnectTries = 0;
      this.reconnectTimer = null;
      this.probeTimer = null;
      this.hostAway = false; // Guest only: the host's connection is down
      this.hostAwayTimer = null;
      this.reclaimTimer = null;
    }

    /** True while moves can't reach the room: this player or the room's host is reconnecting. */
    isWaitingForConnection() {
      return this.isActive() && (this.reconnecting || this.hostAway);
    }

    isActive() {
      return this.status === 'LOBBY' || this.status === 'IN_MATCH';
    }

    connectedHumanCount() {
      return this.humanPeers.filter((p) => p.isHost || p.connected).length;
    }

    isHost() {
      return this.role === 'HOST' && this.isActive();
    }

    isGuest() {
      return this.role === 'GUEST' && this.isActive();
    }

    async initCryptoKeys() {
      const subtle = subtleCrypto();
      if (!this.enableEncryption || !subtle) {
        this.ecdhKeyPair = null;
        this.publicKeyJwk = null;
        return;
      }
      try {
        this.ecdhKeyPair = await subtle.generateKey(
          { name: 'ECDH', namedCurve: 'P-256' },
          true,
          ['deriveKey']
        );
        this.publicKeyJwk = await subtle.exportKey('jwk', this.ecdhKeyPair.publicKey);
      } catch {
        this.ecdhKeyPair = null;
        this.publicKeyJwk = null;
      }
    }

    /** [onKeyReady] runs in the same step that installs the key, before anything can be sent with it. */
    async derivePeerKey(remotePeerId, remoteJwk, onKeyReady = null) {
      const subtle = subtleCrypto();
      if (!subtle || !this.ecdhKeyPair || !remoteJwk) return null;
      try {
        const remotePub = await subtle.importKey(
          'jwk',
          remoteJwk,
          { name: 'ECDH', namedCurve: 'P-256' },
          false,
          []
        );
        const aesKey = await subtle.deriveKey(
          { name: 'ECDH', public: remotePub },
          this.ecdhKeyPair.privateKey,
          { name: 'AES-GCM', length: 256 },
          false,
          ['encrypt', 'decrypt']
        );
        const sorted = [
          `${this.publicKeyJwk.x || ''}.${this.publicKeyJwk.y || ''}`,
          `${remoteJwk.x || ''}.${remoteJwk.y || ''}`
        ].sort().join('|');
        const digest = await subtle.digest('SHA-256', new TextEncoder().encode(sorted));
        const codeBytes = new Uint8Array(digest).slice(0, 4);
        const safetyCode = Array.from(codeBytes, (b) => b.toString(16).padStart(2, '0'))
          .join('')
          .toUpperCase()
          .replace(/(.{4})(.{4})/, '$1-$2');
        this.peerKeys.set(remotePeerId, { aesKey, safetyCode });
        this.protectedPeers.add(remotePeerId);
        this.safetyCode = safetyCode;
        onKeyReady?.();
        return safetyCode;
      } catch {
        return null;
      }
    }

    getEncryptionSummary() {
      if (this.role === 'HOST') {
        const remotePeers = this.humanPeers.filter((p) => !p.isHost && p.connected);
        if (remotePeers.length === 0) {
          return { encrypted: false, encryptionStatus: 'none' };
        }
        let encryptedCount = 0;
        for (const p of remotePeers) {
          if (this.peerKeys.has(p.peerId)) encryptedCount++;
        }
        if (encryptedCount === remotePeers.length) {
          return { encrypted: true, encryptionStatus: 'all' };
        }
        if (encryptedCount > 0) {
          return { encrypted: false, encryptionStatus: 'mixed' };
        }
        if (this.transportMode === TRANSPORT_MODES.WEBRTC) {
          return { encrypted: true, encryptionStatus: 'dtls' };
        }
        return { encrypted: false, encryptionStatus: this.enableEncryption ? 'pending' : 'none' };
      }
      if (this.role === 'GUEST') {
        if (this.hostPeerId && this.peerKeys.has(this.hostPeerId)) {
          return { encrypted: true, encryptionStatus: 'all' };
        }
        if (this.transportMode === TRANSPORT_MODES.WEBRTC && this.guestRtc?.dc?.readyState === 'open') {
          return { encrypted: true, encryptionStatus: 'dtls' };
        }
        return { encrypted: false, encryptionStatus: this.enableEncryption ? 'pending' : 'none' };
      }
      return { encrypted: false, encryptionStatus: 'none' };
    }

    async encryptForPeer(remotePeerId, plainObj) {
      const entry = this.peerKeys.get(remotePeerId);
      const isProtected = Boolean(entry) || this.protectedPeers.has(remotePeerId);
      const subtle = subtleCrypto();
      if (!isProtected) return plainObj;
      if (!entry || !subtle) {
        throw new Error('End-to-end encryption unavailable for protected peer.');
      }
      try {
        const iv = new Uint8Array(12);
        crypto.getRandomValues(iv);
        const plaintext = new TextEncoder().encode(JSON.stringify(plainObj));
        const ctBuf = await subtle.encrypt({ name: 'AES-GCM', iv }, entry.aesKey, plaintext);
        return {
          cwEnc: 1,
          iv: bytesToBase64(iv),
          ct: bytesToBase64(new Uint8Array(ctBuf))
        };
      } catch {
        throw new Error('End-to-end encryption failed for protected peer.');
      }
    }

    async decryptFromPeer(remotePeerId, payload) {
      if (!payload) return payload;
      if (payload.cwEnc !== 1) {
        // Once a peer has a key, only the key exchange itself may be plaintext. Anything else was not
        // written by that peer, however the relay labels it.
        const isKeyExchange = payload.kind === 'hello' || payload.kind === 'host_welcome';
        return this.protectedPeers.has(remotePeerId) && !isKeyExchange ? null : payload;
      }
      const entry = this.peerKeys.get(remotePeerId);
      const subtle = subtleCrypto();
      if (!entry || !subtle) return null;
      try {
        const iv = base64ToBytes(payload.iv);
        const ct = base64ToBytes(payload.ct);
        const plainBuf = await subtle.decrypt({ name: 'AES-GCM', iv }, entry.aesKey, ct);
        return JSON.parse(new TextDecoder().decode(plainBuf));
      } catch {
        return null;
      }
    }

    setStatus(nextStatus, detail = '') {
      this.status = nextStatus;
      const enc = this.getEncryptionSummary();
      this.callbacks.onStatusChange({
        status: this.status,
        role: this.role,
        transportMode: this.transportMode,
        roomCode: this.roomCode,
        mySeatIndex: this.mySeatIndex,
        safetyCode: this.safetyCode,
        encrypted: enc.encrypted,
        encryptionStatus: enc.encryptionStatus,
        reconnecting: this.reconnecting,
        hostAway: this.hostAway,
        detail
      });
    }

    buildInviteUrl(baseHref) {
      if (!this.roomCode || this.transportMode === TRANSPORT_MODES.WEBRTC) return '';
      try {
        const href = baseHref || (typeof window !== 'undefined' && window.location ? window.location.href : 'https://senorsunday.github.io/competitive-words/play/');
        const url = new URL(href);
        if (this.transportMode === TRANSPORT_MODES.LOCAL_TAB) {
          url.searchParams.delete('room');
          url.searchParams.delete('relay');
          url.searchParams.set('localroom', this.roomCode);
          return url.toString();
        }
        url.searchParams.delete('localroom');
        url.searchParams.set('room', this.roomCode);
        if (this.relayUrl && this.relayUrl !== DEFAULT_RELAY_URL) {
          url.searchParams.set('relay', this.relayUrl);
        } else {
          url.searchParams.delete('relay');
        }
        return url.toString();
      } catch {
        if (this.transportMode === TRANSPORT_MODES.LOCAL_TAB) {
          return `?localroom=${encodeURIComponent(this.roomCode)}`;
        }
        return `?room=${encodeURIComponent(this.roomCode)}`;
      }
    }

    cancelActiveAttempt(reason = 'Connection cancelled') {
      const attempt = this._activeAttempt;
      if (!attempt) return;
      attempt.active = false;
      this._activeAttempt = null;
      if (attempt.timer) {
        clearTimeout(attempt.timer);
      }
      if (attempt.socket) {
        try {
          attempt.socket.onopen = null;
          attempt.socket.onmessage = null;
          attempt.socket.onerror = null;
          attempt.socket.onclose = null;
          attempt.socket.close();
        } catch {}
      }
      if (!attempt.settled) {
        attempt.settled = true;
        attempt.reject(new Error(reason));
      }
    }

    async hostRoom({ displayName, relayUrl, matchConfig } = {}) {
      this.leaveRoom(true);
      const opSeq = ++this._connectSeq;
      this.transportMode = TRANSPORT_MODES.RELAY;
      this.role = 'HOST';
      this.displayName = (displayName || 'Host').trim().slice(0, 24) || 'Host';
      this.relayUrl = (relayUrl || DEFAULT_RELAY_URL).trim() || DEFAULT_RELAY_URL;
      if (matchConfig) {
        this.matchConfig = { ...this.matchConfig, ...matchConfig };
        if (this.matchConfig.gameMode) {
          this.matchConfig.gameMode = normalizeGameMode(this.matchConfig.gameMode);
        }
      }
      this.mySeatIndex = 0;
      this.hostPeerId = this.peerId;
      this.humanPeers = [{
        peerId: this.peerId,
        displayName: this.displayName,
        ready: true,
        isHost: true,
        connected: true
      }];
      await this.initCryptoKeys();
      if (opSeq !== this._connectSeq) {
        throw new Error('Connection cancelled');
      }
      return this.connectSocket(() => {
        this.sendEnvelope({ type: 'create_room', peerId: this.peerId });
      });
    }

    async joinRoom({ roomCode, displayName, relayUrl } = {}) {
      const normalized = String(roomCode || '').trim().toUpperCase().replace(/[^A-Z0-9]/g, '');
      if (normalized.length < 4 || normalized.length > 10) {
        const msg = 'Enter a valid 6-character room code.';
        this.callbacks.onError(msg);
        throw new Error(msg);
      }
      this.leaveRoom(true);
      const opSeq = ++this._connectSeq;
      this.transportMode = TRANSPORT_MODES.RELAY;
      this.role = 'GUEST';
      this.roomCode = normalized;
      this.displayName = (displayName || 'Guest').trim().slice(0, 24) || 'Guest';
      this.relayUrl = (relayUrl || DEFAULT_RELAY_URL).trim() || DEFAULT_RELAY_URL;
      await this.initCryptoKeys();
      if (opSeq !== this._connectSeq) {
        throw new Error('Connection cancelled');
      }
      return this.connectSocket(() => {
        this.sendEnvelope({
          type: 'join_room',
          room: this.roomCode,
          peerId: this.peerId
        });
      });
    }

    // ---- Direct P2P WebRTC Transport (Zero-Server Manual Signaling) ----

    async hostDirectWebRtc({ displayName, matchConfig } = {}) {
      this.leaveRoom(true);
      const opSeq = ++this._connectSeq;
      this.transportMode = TRANSPORT_MODES.WEBRTC;
      this.role = 'HOST';
      this.roomCode = generateRoomCode(6);
      this.displayName = (displayName || 'Host').trim().slice(0, 24) || 'Host';
      if (matchConfig) {
        this.matchConfig = { ...this.matchConfig, ...matchConfig };
        if (this.matchConfig.gameMode) {
          this.matchConfig.gameMode = normalizeGameMode(this.matchConfig.gameMode);
        }
      }
      this.mySeatIndex = 0;
      this.hostPeerId = this.peerId;
      this.humanPeers = [{
        peerId: this.peerId,
        displayName: this.displayName,
        ready: true,
        isHost: true,
        connected: true
      }];
      await this.initCryptoKeys();
      if (opSeq !== this._connectSeq) {
        throw new Error('Connection cancelled');
      }
      this.setStatus('LOBBY', `Direct P2P room ${this.roomCode} created`);
      try {
        const invite = await this.createDirectOfferInvite();
        if (opSeq !== this._connectSeq) {
          throw new Error('Connection cancelled');
        }
        return {
          roomCode: this.roomCode,
          role: 'HOST',
          slotKey: invite.slotKey,
          inviteCode: invite.inviteCode
        };
      } catch (err) {
        if (opSeq === this._connectSeq) {
          this.leaveRoom(true);
          const msg = err?.message || 'Could not initialize Direct P2P WebRTC room.';
          this.setStatus('DISCONNECTED', msg);
          this.callbacks.onError(msg);
        }
        throw err;
      }
    }

    async createDirectOfferInvite() {
      if (this.role !== 'HOST' || this.transportMode !== TRANSPORT_MODES.WEBRTC || !this.isActive()) {
        throw new Error('Start hosting a Direct P2P room before generating invite codes.');
      }
      if (this.connectedHumanCount() >= this.maxPlayers) {
        throw new Error('Room is full (4 players max).');
      }
      const opSeq = this._connectSeq;
      const pc = this.rtcPeerConnectionFactory({ iceServers: this.iceServers });
      const dc = pc.createDataChannel('cw-game', { ordered: true });
      const slotKey = randomId('slot').slice(0, 12);
      try {
        const offer = await pc.createOffer();
        await pc.setLocalDescription(offer);
        await waitForIceGatheringComplete(pc, this.iceGatherTimeoutMs);
        if (opSeq !== this._connectSeq) {
          try { dc.close(); } catch {}
          try { pc.close(); } catch {}
          throw new Error('Connection cancelled');
        }
        const sdp = pc.localDescription?.sdp || offer?.sdp;
        if (!sdp) {
          throw new Error('WebRTC failed to produce a local session offer.');
        }
        const inviteCode = await encodeSignalToken({
          v: 1,
          kind: 'offer',
          room: this.roomCode,
          peerId: this.peerId,
          hostName: this.displayName,
          slot: slotKey,
          sdp
        });
        if (opSeq !== this._connectSeq) {
          try { dc.close(); } catch {}
          try { pc.close(); } catch {}
          throw new Error('Connection cancelled');
        }
        this.pendingOffers.set(slotKey, { slotKey, pc, dc, inviteCode, createdAt: Date.now() });
        this.activeInviteCode = inviteCode;
        this.emitLobbySnapshot();
        return { slotKey, inviteCode, roomCode: this.roomCode };
      } catch (err) {
        try { dc.close(); } catch {}
        try { pc.close(); } catch {}
        throw err;
      }
    }

    async acceptDirectReply(rawReplyCode) {
      if (this.role !== 'HOST' || this.transportMode !== TRANSPORT_MODES.WEBRTC || !this.isActive()) {
        throw new Error('Only an active Direct P2P host can accept guest reply codes.');
      }
      const data = await decodeSignalToken(rawReplyCode);
      if (data.kind !== 'answer') {
        throw new Error('Expected a guest reply code, not a host invite code.');
      }
      if (data.room && this.roomCode && data.room !== this.roomCode) {
        throw new Error(`Reply code belongs to room ${data.room}, not ${this.roomCode}.`);
      }
      if (data.peerId === this.peerId) {
        throw new Error('Cannot connect to your own reply code.');
      }
      const pending = (data.slot && this.pendingOffers.get(data.slot)) || this.pendingOffers.values().next().value;
      if (!pending) {
        throw new Error('No pending guest invite found. Generate a new invite code first.');
      }
      const existingPeer = this.humanPeers.find((p) => p.peerId === data.peerId);
      if (!existingPeer && this.connectedHumanCount() >= this.maxPlayers) {
        throw new Error('Room is full (4 players max).');
      }

      this.pendingOffers.delete(pending.slotKey);
      if (this.activeInviteCode === pending.inviteCode) {
        const nextPending = this.pendingOffers.values().next().value;
        this.activeInviteCode = nextPending ? nextPending.inviteCode : '';
      }

      const remotePeerId = data.peerId;
      const prevEntry = this.rtcPeers.get(remotePeerId);
      if (prevEntry) {
        this._closeRtcEntry(prevEntry);
      }
      const entry = { pc: pending.pc, dc: pending.dc, slotKey: pending.slotKey, closed: false };
      this.rtcPeers.set(remotePeerId, entry);
      this._wireHostDataChannel(remotePeerId, entry, this._connectSeq);

      try {
        await pending.pc.setRemoteDescription({ type: 'answer', sdp: data.sdp });
      } catch (err) {
        this.rtcPeers.delete(remotePeerId);
        this._closeRtcEntry(entry);
        throw new Error(`Could not apply guest reply: ${err?.message || 'WebRTC negotiation failed'}`);
      }

      this.emitLobbySnapshot();
      return {
        ok: true,
        peerId: remotePeerId,
        guestName: String(data.guestName || 'Guest').trim().slice(0, 24) || 'Guest'
      };
    }

    _wireHostDataChannel(remotePeerId, entry, opSeq) {
      const { pc, dc } = entry;
      const isCurrent = () => opSeq === this._connectSeq && this.rtcPeers.get(remotePeerId) === entry;
      let opened = false;
      const handleOpen = () => {
        if (!isCurrent() || opened) return;
        opened = true;
        this.handleRawMessage({ type: 'peer_joined', peerId: remotePeerId }, null);
      };
      const handleDisconnect = () => {
        if (!isCurrent() || entry.closed) return;
        entry.closed = true;
        this.rtcPeers.delete(remotePeerId);
        this._closeRtcEntry(entry);
        this.handleRawMessage({ type: 'peer_left', peerId: remotePeerId }, null);
      };
      dc.onopen = handleOpen;
      dc.onmessage = (ev) => {
        if (!isCurrent()) return;
        let parsed;
        try {
          parsed = typeof ev.data === 'string' ? JSON.parse(ev.data) : ev.data;
        } catch {
          return;
        }
        // Reject transport lifecycle envelopes from peers; only accept relay frames over DataChannel.
        if (!parsed || typeof parsed !== 'object' || parsed.type !== 'relay') return;
        this.handleRawMessage({
          type: 'relay',
          room: this.roomCode,
          peerId: remotePeerId,
          target: parsed.target || '',
          payload: parsed.payload
        }, null);
      };
      dc.onclose = handleDisconnect;
      dc.onerror = () => {
        if (!isCurrent()) return;
        this.callbacks.onError('Direct P2P connection error with guest.');
      };
      pc.onconnectionstatechange = () => {
        if (!isCurrent()) return;
        if (pc.connectionState === 'failed' || pc.connectionState === 'closed') {
          handleDisconnect();
        }
      };
      if (dc.readyState === 'open') {
        handleOpen();
      }
    }

    async joinDirectWebRtc({ inviteCode, displayName } = {}) {
      const data = await decodeSignalToken(inviteCode);
      if (data.kind !== 'offer') {
        throw new Error('Expected a host invite code, not a guest reply code.');
      }
      this.leaveRoom(true);
      const opSeq = ++this._connectSeq;
      this.transportMode = TRANSPORT_MODES.WEBRTC;
      this.role = 'GUEST';
      this.roomCode = String(data.room || generateRoomCode(6)).trim().toUpperCase();
      this.hostPeerId = data.peerId;
      this.displayName = (displayName || 'Guest').trim().slice(0, 24) || 'Guest';
      await this.initCryptoKeys();
      if (opSeq !== this._connectSeq) {
        throw new Error('Connection cancelled');
      }

      const pc = this.rtcPeerConnectionFactory({ iceServers: this.iceServers });
      const guestEntry = { pc, dc: null, hostPeerId: this.hostPeerId, replyCode: '', closed: false, helloSent: false };
      this.guestRtc = guestEntry;

      const wireGuestDc = (dc) => {
        if (opSeq !== this._connectSeq || this.guestRtc !== guestEntry) return;
        guestEntry.dc = dc;
        const onOpen = async () => {
          if (opSeq !== this._connectSeq || this.guestRtc !== guestEntry || guestEntry.helloSent) return;
          guestEntry.helloSent = true;
          this.setStatus(this.status === 'IN_MATCH' ? 'IN_MATCH' : 'LOBBY', 'Direct P2P channel connected');
          await this.sendHello();
          this.emitLobbySnapshot();
        };
        const onClose = () => {
          if (opSeq !== this._connectSeq || this.guestRtc !== guestEntry || guestEntry.closed) return;
          guestEntry.closed = true;
          this.handleRawMessage({ type: 'peer_left', peerId: this.hostPeerId }, null);
        };
        dc.onopen = onOpen;
        dc.onmessage = (ev) => {
          if (opSeq !== this._connectSeq || this.guestRtc !== guestEntry) return;
          let parsed;
          try {
            parsed = typeof ev.data === 'string' ? JSON.parse(ev.data) : ev.data;
          } catch {
            return;
          }
          // Reject transport lifecycle envelopes from peers; only accept relay frames over DataChannel.
          if (!parsed || typeof parsed !== 'object' || parsed.type !== 'relay') return;
          this.handleRawMessage({
            type: 'relay',
            room: this.roomCode,
            peerId: this.hostPeerId,
            target: parsed.target || '',
            payload: parsed.payload
          }, null);
        };
        dc.onclose = onClose;
        dc.onerror = () => {
          if (opSeq !== this._connectSeq || this.guestRtc !== guestEntry) return;
          this.callbacks.onError('Direct P2P connection error with host.');
        };
        if (dc.readyState === 'open') {
          onOpen();
        }
      };

      pc.ondatachannel = (ev) => {
        if (ev && ev.channel) wireGuestDc(ev.channel);
      };
      pc.onconnectionstatechange = () => {
        if (opSeq !== this._connectSeq || this.guestRtc !== guestEntry || guestEntry.closed) return;
        if (pc.connectionState === 'failed' || pc.connectionState === 'closed') {
          guestEntry.closed = true;
          this.handleRawMessage({ type: 'peer_left', peerId: this.hostPeerId }, null);
        }
      };

      try {
        await pc.setRemoteDescription({ type: 'offer', sdp: data.sdp });
        const answer = await pc.createAnswer();
        await pc.setLocalDescription(answer);
        await waitForIceGatheringComplete(pc, this.iceGatherTimeoutMs);
        if (opSeq !== this._connectSeq) {
          this._closeRtcEntry(guestEntry);
          throw new Error('Connection cancelled');
        }
        const sdp = pc.localDescription?.sdp || answer?.sdp;
        if (!sdp) {
          throw new Error('WebRTC failed to produce a reply answer.');
        }
        const replyCode = await encodeSignalToken({
          v: 1,
          kind: 'answer',
          room: this.roomCode,
          peerId: this.peerId,
          guestName: this.displayName,
          slot: data.slot || '',
          sdp
        });
        if (opSeq !== this._connectSeq) {
          this._closeRtcEntry(guestEntry);
          throw new Error('Connection cancelled');
        }
        guestEntry.replyCode = replyCode;
        this.activeReplyCode = replyCode;
        this.setStatus('LOBBY', 'Reply code ready — send it to the host to connect');
        this.emitLobbySnapshot();
        return {
          roomCode: this.roomCode,
          role: 'GUEST',
          hostPeerId: this.hostPeerId,
          hostName: data.hostName || 'Host',
          replyCode
        };
      } catch (err) {
        this._closeRtcEntry(guestEntry);
        if (opSeq === this._connectSeq) {
          this.leaveRoom(true);
          const msg = err?.message || 'Could not process host invite code.';
          this.setStatus('DISCONNECTED', msg);
          this.callbacks.onError(msg);
        }
        throw err;
      }
    }

    _closeRtcEntry(entry) {
      if (!entry) return;
      if (entry.dc) {
        try {
          entry.dc.onopen = null;
          entry.dc.onmessage = null;
          entry.dc.onclose = null;
          entry.dc.onerror = null;
          entry.dc.close();
        } catch {}
      }
      if (entry.pc) {
        try {
          entry.pc.ondatachannel = null;
          entry.pc.onconnectionstatechange = null;
          entry.pc.onicecandidate = null;
          entry.pc.onicegatheringstatechange = null;
          entry.pc.close();
        } catch {}
      }
    }

    // ---- Same-Browser Local Tab Transport (BroadcastChannel) ----

    async hostLocalTabRoom({ displayName, matchConfig } = {}) {
      this.leaveRoom(true);
      const opSeq = ++this._connectSeq;
      this.transportMode = TRANSPORT_MODES.LOCAL_TAB;
      this.role = 'HOST';
      this.roomCode = generateRoomCode(6);
      this.displayName = (displayName || 'Host').trim().slice(0, 24) || 'Host';
      if (matchConfig) {
        this.matchConfig = { ...this.matchConfig, ...matchConfig };
        if (this.matchConfig.gameMode) {
          this.matchConfig.gameMode = normalizeGameMode(this.matchConfig.gameMode);
        }
      }
      this.mySeatIndex = 0;
      this.hostPeerId = this.peerId;
      this.humanPeers = [{
        peerId: this.peerId,
        displayName: this.displayName,
        ready: true,
        isHost: true,
        connected: true
      }];
      await this.initCryptoKeys();
      if (opSeq !== this._connectSeq) {
        throw new Error('Connection cancelled');
      }
      try {
        this.localChannel = this.broadcastChannelFactory(`cw-local-room-${this.roomCode}`);
      } catch (err) {
        this.leaveRoom(true);
        const msg = err?.message || 'BroadcastChannel is unavailable in this browser.';
        this.setStatus('DISCONNECTED', msg);
        this.callbacks.onError(msg);
        throw err;
      }
      this.localChannel.onmessage = (ev) => this.handleLocalChannelMessage(ev?.data, opSeq);
      this.setStatus('LOBBY', `Local tab room ${this.roomCode} created`);
      this.emitLobbySnapshot();
      return {
        roomCode: this.roomCode,
        role: 'HOST',
        inviteUrl: this.buildInviteUrl()
      };
    }

    async joinLocalTabRoom({ roomCode, displayName, timeoutMs = 4000 } = {}) {
      const normalized = String(roomCode || '').trim().toUpperCase().replace(/[^A-Z0-9]/g, '');
      if (normalized.length < 4 || normalized.length > 10) {
        const msg = 'Enter a valid 6-character local room code.';
        this.callbacks.onError(msg);
        throw new Error(msg);
      }
      this.leaveRoom(true);
      const opSeq = ++this._connectSeq;
      this.transportMode = TRANSPORT_MODES.LOCAL_TAB;
      this.role = 'GUEST';
      this.roomCode = normalized;
      this.displayName = (displayName || 'Guest').trim().slice(0, 24) || 'Guest';
      await this.initCryptoKeys();
      if (opSeq !== this._connectSeq) {
        throw new Error('Connection cancelled');
      }

      this.cancelActiveAttempt('Connection superseded');
      this.setStatus('CONNECTING', `Looking for local room ${this.roomCode} in another tab…`);

      return new Promise((resolve, reject) => {
        const attempt = {
          id: opSeq,
          active: true,
          settled: false,
          socket: null,
          timer: null,
          resolve,
          reject
        };
        this._activeAttempt = attempt;
        attempt.settleReady = (val) => {
          if (!attempt.active || attempt.settled) return;
          attempt.settled = true;
          clearTimeout(attempt.timer);
          attempt.timer = null;
          if (this._activeAttempt === attempt) this._activeAttempt = null;
          resolve(val);
        };
        attempt.settleFail = (err) => {
          if (!attempt.active || attempt.settled) return;
          attempt.settled = true;
          clearTimeout(attempt.timer);
          attempt.timer = null;
          attempt.active = false;
          if (this._activeAttempt === attempt) this._activeAttempt = null;
          reject(err);
        };

        try {
          this.localChannel = this.broadcastChannelFactory(`cw-local-room-${this.roomCode}`);
        } catch (err) {
          const msg = err?.message || 'BroadcastChannel is unavailable in this browser.';
          this.callbacks.onError(msg);
          this.setStatus('DISCONNECTED', msg);
          attempt.settleFail(err);
          return;
        }

        this.localChannel.onmessage = (ev) => this.handleLocalChannelMessage(ev?.data, opSeq, attempt);
        attempt.timer = setTimeout(() => {
          if (!attempt.active || attempt.settled) return;
          const msg = `No local host tab found for room ${this.roomCode}. Open a host room in another tab of this same browser.`;
          this.callbacks.onError(msg);
          attempt.settleFail(new Error(msg));
          this.leaveRoom(true);
          this.setStatus('DISCONNECTED', msg);
        }, Math.max(300, timeoutMs));
        this.localJoinTimer = attempt.timer;

        this.localChannel.postMessage({
          sys: 'join_req',
          from: this.peerId,
          room: this.roomCode
        });
      });
    }

    async handleLocalChannelMessage(msg, opSeq, attempt = this._activeAttempt) {
      if (opSeq !== this._connectSeq || !msg || typeof msg !== 'object') return;
      if (msg.room && this.roomCode && msg.room !== this.roomCode) return;
      const sender = msg.from || msg.peerId;
      if (!sender || sender === this.peerId) return;
      if (msg.target && msg.target !== this.peerId) return;

      switch (msg.sys) {
        case 'join_req': {
          if (this.role !== 'HOST' || !this.localChannel) return;
          const exists = this.humanPeers.some((p) => p.peerId === sender);
          if (!exists && this.connectedHumanCount() >= this.maxPlayers) {
            this.localChannel.postMessage({
              sys: 'join_error',
              from: this.peerId,
              target: sender,
              room: this.roomCode,
              error: 'Room is full (4 players max).'
            });
            return;
          }
          this.localChannel.postMessage({
            sys: 'join_ack',
            from: this.peerId,
            target: sender,
            room: this.roomCode
          });
          await this.handleRawMessage({ type: 'peer_joined', peerId: sender }, null);
          break;
        }
        case 'join_ack': {
          if (this.role !== 'GUEST') return;
          if (this.localJoinTimer) {
            clearTimeout(this.localJoinTimer);
            this.localJoinTimer = null;
          }
          this.hostPeerId = sender;
          this.setStatus('LOBBY', `Joined local tab room ${this.roomCode}`);
          await this.sendHello();
          if (opSeq !== this._connectSeq) return;
          if (attempt?.settleReady) {
            attempt.settleReady({ roomCode: this.roomCode, role: 'GUEST' });
          }
          break;
        }
        case 'join_error': {
          if (this.role !== 'GUEST') return;
          const errMsg = msg.error || 'Could not join local room.';
          this.callbacks.onError(errMsg);
          if (attempt?.settleFail) attempt.settleFail(new Error(errMsg));
          this.leaveRoom(true);
          this.setStatus('DISCONNECTED', errMsg);
          break;
        }
        case 'peer_left': {
          await this.handleRawMessage({ type: 'peer_left', peerId: sender }, null);
          break;
        }
        case 'relay': {
          await this.handleRawMessage({
            type: 'relay',
            room: this.roomCode,
            peerId: sender,
            target: msg.target || '',
            payload: msg.payload
          }, null);
          break;
        }
      }
    }

    connectSocket(onOpenAction) {
      this.cancelActiveAttempt('Connection superseded');
      this.setStatus('CONNECTING', `Connecting to ${this.relayUrl}…`);
      return new Promise((resolve, reject) => {
        const attempt = {
          id: ++this._connectSeq,
          active: true,
          settled: false,
          socket: null,
          resolve,
          reject
        };
        this._activeAttempt = attempt;

        const settleReady = (val) => {
          if (!attempt.active || attempt.settled) return;
          attempt.settled = true;
          attempt.resolve(val);
        };
        const settleFail = (err) => {
          if (!attempt.active || attempt.settled) return;
          attempt.settled = true;
          attempt.reject(err);
        };
        attempt.settleReady = settleReady;
        attempt.settleFail = settleFail;

        let socket;
        try {
          socket = this.webSocketFactory(this.relayUrl);
        } catch (err) {
          attempt.active = false;
          if (this._activeAttempt === attempt) this._activeAttempt = null;
          this.setStatus('DISCONNECTED', err.message);
          this.callbacks.onError(`Could not open WebSocket: ${err.message}`);
          if (!attempt.settled) {
            attempt.settled = true;
            reject(err);
          }
          return;
        }
        attempt.socket = socket;
        this.ws = socket;

        socket.onopen = () => {
          if (!attempt.active || this.ws !== socket) return;
          onOpenAction();
          this.startRelayKeepalive(socket);
        };
        socket.onmessage = (event) => {
          if (!attempt.active || this.ws !== socket) return;
          this.handleRawMessage(event.data, attempt);
        };
        socket.onerror = () => {
          if (!attempt.active || this.ws !== socket) return;
          const msg = `Connection failed to ${this.relayUrl}. Check that the relay server is online.`;
          this.callbacks.onError(msg);
          settleFail(new Error(msg));
        };
        socket.onclose = () => {
          if (!attempt.active || this.ws !== socket) return;
          const wasActive = this.isActive();
          this.stopRelayKeepalive();
          this.ws = null;
          if (this._activeAttempt === attempt) this._activeAttempt = null;
          settleFail(new Error('WebSocket closed before joining room'));
          attempt.active = false;
          if (wasActive) this.beginReconnect();
          else this.setStatus('DISCONNECTED', '');
        };
      });
    }

    // ---- Coming back after a dropped connection ----
    // The match stays on screen while the player's browser tries to get back into the room. The host shows the
    // relay its secret token and keeps its code; a guest joins again and shows the host its seat token.

    beginReconnect() {
      if (this.reconnecting) return;
      this.reconnecting = true;
      this.reconnectTries = 0;
      this.stopWaitingForHost();
      clearTimeout(this.probeTimer);
      this.probeTimer = null;
      this.setStatus(this.status, 'Connection lost. Reconnecting…');
      this.scheduleReconnect();
    }

    scheduleReconnect() {
      clearTimeout(this.reconnectTimer);
      if (this.reconnectTries >= MAX_RECONNECT_TRIES) {
        this.leaveRoomSilentlyKeepingCode();
        return;
      }
      const delay = this.reconnectDelaysMs[Math.min(this.reconnectTries, this.reconnectDelaysMs.length - 1)];
      this.reconnectTries++;
      this.reconnectTimer = setTimeout(() => this.tryReconnect(), delay);
      this.reconnectTimer.unref?.();
    }

    /** Ends the room for this player, who can still see the code to try by hand. */
    leaveRoomSilentlyKeepingCode() {
      const { roomCode } = this;
      this.leaveRoom(true);
      this.roomCode = roomCode;
      this.setStatus('DISCONNECTED', 'Disconnected from room.');
    }

    /** One try. Any failure, an error from the relay included, leads to the next one. */
    tryReconnect() {
      clearTimeout(this.reconnectTimer);
      if (!this.reconnecting) return;
      this.dropSocket();
      const attempt = { id: this._connectSeq, active: true, settled: true, socket: null };
      this._activeAttempt = attempt;
      const fail = () => {
        if (!attempt.active) return;
        attempt.active = false;
        clearTimeout(attempt.timer);
        this.dropSocket();
        this.scheduleReconnect();
      };
      attempt.fail = fail;
      let socket;
      try {
        socket = this.webSocketFactory(this.relayUrl);
      } catch {
        fail();
        return;
      }
      attempt.socket = socket;
      this.ws = socket;
      attempt.timer = setTimeout(fail, this.rejoinTimeoutMs);
      attempt.timer.unref?.();
      socket.onopen = () => {
        if (!attempt.active || this.ws !== socket) return;
        // The relay may still hold a guest's dead connection, and its ID with it, so a guest gets a new ID.
        if (this.role === 'GUEST') this.peerId = randomId('web');
        this.sendJoin();
      };
      socket.onmessage = (event) => {
        if (attempt.active && this.ws === socket) this.handleRawMessage(event.data, attempt);
      };
      socket.onerror = () => {};
      socket.onclose = () => {
        if (!attempt.active || this.ws !== socket) return;
        if (this.reconnecting) {
          fail();
          return;
        }
        attempt.active = false;
        this.stopRelayKeepalive();
        this.ws = null;
        if (this._activeAttempt === attempt) this._activeAttempt = null;
        this.beginReconnect();
      };
    }

    sendJoin() {
      this.sendEnvelope({
        type: 'join_room',
        room: this.roomCode,
        peerId: this.peerId,
        ...(this.role === 'HOST' ? { hostToken: this.hostToken } : {})
      });
    }

    dropSocket() {
      const socket = this.ws;
      this.ws = null;
      this.stopRelayKeepalive();
      if (!socket) return;
      socket.onopen = null;
      socket.onmessage = null;
      socket.onerror = null;
      socket.onclose = null;
      try {
        socket.close();
      } catch {}
    }

    /** Back in the room: [peers] are the IDs the relay has in it now. */
    async finishReconnect(attempt, peers) {
      clearTimeout(attempt?.timer);
      this.reconnecting = false;
      this.reconnectTries = 0;
      this.startRelayKeepalive(this.ws);
      this.peerKeys.clear();
      this.protectedPeers.clear();
      if (this.role === 'HOST') {
        this.hostPeerId = this.peerId;
        // Each guest says hello again and is connected from then on.
        for (const p of this.humanPeers) p.connected = p.isHost;
        if (this.status === 'LOBBY') {
          this.humanPeers = this.humanPeers.filter((p) => p.isHost || peers.includes(p.peerId));
        }
        this.setStatus(this.status, 'Connected again');
        await this.broadcastLobbyState();
        return;
      }
      if (!peers.includes(this.hostPeerId)) {
        this.startWaitingForHost();
        return;
      }
      this.setStatus(this.status, 'Connected again');
      await this.sendHello();
    }

    /**
     * Looks whether the connection still works, for a page that was in the background or a device that was
     * offline: its socket can look open long after the relay is gone. Joining the room one is in only makes the
     * relay answer.
     */
    checkConnection() {
      if (this.transportMode !== TRANSPORT_MODES.RELAY || !this.isActive()) return;
      if (this.reconnecting) {
        // No need to sit out the wait: something just changed. An open try goes on.
        if (!this._activeAttempt?.active) {
          this.reconnectTries = 0;
          this.tryReconnect();
        }
        return;
      }
      if (this.probeTimer || !this.ws || this.ws.readyState !== 1) return;
      this.sendJoin();
      this.probeTimer = setTimeout(() => {
        this.probeTimer = null;
        if (this._activeAttempt) this._activeAttempt.active = false;
        this._activeAttempt = null;
        this.dropSocket();
        this.beginReconnect();
      }, this.rejoinTimeoutMs);
      this.probeTimer.unref?.();
    }

    startWaitingForHost() {
      this.hostAway = true;
      clearTimeout(this.hostAwayTimer);
      this.setStatus(this.status, 'The host lost their connection. Waiting for them…');
      // A match waits as long as the player likes. A lobby has nothing to wait for if the host doesn't return.
      if (this.status !== 'LOBBY') return;
      this.hostAwayTimer = setTimeout(() => this.closeAfterHostLeft(), this.hostAwayLobbyMs);
      this.hostAwayTimer.unref?.();
    }

    stopWaitingForHost() {
      clearTimeout(this.hostAwayTimer);
      this.hostAwayTimer = null;
      this.hostAway = false;
    }

    closeAfterHostLeft() {
      this.leaveRoom(true);
      this.setStatus('DISCONNECTED', 'Host closed the room');
      this.callbacks.onError('The host left, so this room is closed.');
    }

    /** What the host's page needs to open this room again after a reload. */
    getHostSnapshot() {
      if (this.role !== 'HOST' || !this.isActive() || this.transportMode !== TRANSPORT_MODES.RELAY || !this.hostToken) {
        return null;
      }
      return {
        roomCode: this.roomCode,
        hostToken: this.hostToken,
        peerId: this.peerId,
        displayName: this.displayName,
        relayUrl: this.relayUrl,
        status: this.status,
        matchConfig: this.matchConfig,
        aiFillCount: this.aiFillCount,
        humanPeers: this.humanPeers,
        matchSeats: this.matchSeats
      };
    }

    /** Opens a room from [snapshot] again. [inMatch] says whether the page has the match back as well. */
    async resumeHosting(snapshot, inMatch) {
      this.leaveRoom(true);
      const opSeq = ++this._connectSeq;
      this.role = 'HOST';
      for (const key of ['roomCode', 'hostToken', 'peerId', 'displayName', 'relayUrl', 'aiFillCount']) this[key] = snapshot[key];
      this.hostPeerId = this.peerId;
      this.matchConfig = { ...this.matchConfig, ...snapshot.matchConfig };
      this.humanPeers = snapshot.humanPeers.map((p) => ({ ...p, connected: Boolean(p.isHost) }));
      this.matchSeats = inMatch ? snapshot.matchSeats : [];
      await this.initCryptoKeys();
      if (opSeq !== this._connectSeq) return;
      this.status = inMatch ? 'IN_MATCH' : 'LOBBY';
      this.beginReconnect();
    }

    sendHello() {
      let arrived;
      const welcome = {
        promise: new Promise((resolve) => { arrived = resolve; }),
        arrived: () => {
          clearTimeout(timer);
          if (this.hostWelcome === welcome) this.hostWelcome = null;
          arrived();
        }
      };
      const timer = setTimeout(welcome.arrived, HOST_WELCOME_TIMEOUT_MS);
      timer.unref?.();
      this.hostWelcome = welcome;
      return this.sendRelay(this.hostPeerId, {
        kind: 'hello',
        displayName: this.displayName,
        pubKeyJwk: this.publicKeyJwk
      }, false);
    }

    startRelayKeepalive(socket) {
      this.stopRelayKeepalive();
      this.keepaliveTimer = setInterval(() => {
        if (this.ws !== socket) {
          this.stopRelayKeepalive();
        } else if (this.isActive()) {
          this.sendEnvelope({ type: 'relay', room: this.roomCode, peerId: this.peerId, target: RELAY_KEEPALIVE_TARGET });
        }
      }, this.relayKeepaliveMs);
      this.keepaliveTimer.unref?.();
    }

    stopRelayKeepalive() {
      clearInterval(this.keepaliveTimer);
      this.keepaliveTimer = null;
    }

    sendEnvelope(env) {
      if (!this.ws || this.ws.readyState !== 1) return false;
      this.ws.send(JSON.stringify(env));
      return true;
    }

    async sendRelay(targetPeerId, payloadObj, allowEncryption = true) {
      let body = payloadObj;
      // The host refuses plaintext once it has our key, so wait until we have its key too.
      if (allowEncryption && this.hostWelcome) await this.hostWelcome.promise;
      // No await for a peer without a key: a plaintext message must leave before the key exchange does,
      // because the peer refuses plaintext afterwards.
      if (allowEncryption && targetPeerId && this.protectedPeers.has(targetPeerId)) {
        try {
          body = await this.encryptForPeer(targetPeerId, payloadObj);
        } catch (err) {
          this.callbacks.onError(err?.message || 'End-to-end encryption failed.');
          return false;
        }
      }
      if (this.transportMode === TRANSPORT_MODES.WEBRTC) {
        const frame = JSON.stringify({
          type: 'relay',
          room: this.roomCode,
          peerId: this.peerId,
          target: targetPeerId || '',
          payload: body
        });
        const dc = this.role === 'HOST'
          ? this.rtcPeers.get(targetPeerId)?.dc
          : this.guestRtc?.dc;
        if (!dc || dc.readyState !== 'open') return false;
        try {
          dc.send(frame);
          return true;
        } catch {
          return false;
        }
      }
      if (this.transportMode === TRANSPORT_MODES.LOCAL_TAB) {
        if (!this.localChannel) return false;
        try {
          this.localChannel.postMessage({
            sys: 'relay',
            room: this.roomCode,
            peerId: this.peerId,
            target: targetPeerId || '',
            payload: body
          });
          return true;
        } catch {
          return false;
        }
      }
      if (!this.ws || this.ws.readyState !== 1) return false;
      return this.sendEnvelope({
        type: 'relay',
        room: this.roomCode,
        peerId: this.peerId,
        target: targetPeerId || '',
        payload: body
      });
    }

    async handleRawMessage(raw, attempt = this._activeAttempt) {
      if (attempt && !attempt.active) return;
      let env;
      try {
        env = typeof raw === 'string' ? JSON.parse(raw) : raw;
      } catch {
        return;
      }
      if (!env || !env.type) return;

      switch (env.type) {
        case 'room_created': {
          if (this.reconnecting) {
            // The relay had forgotten the room, for example in a restart. It normally gives the old code back.
            const moved = env.room !== this.roomCode;
            this.roomCode = env.room;
            this.hostToken = env.hostToken || null;
            await this.finishReconnect(attempt, []);
            if (moved) this.callbacks.onError(`This room has a new code: ${env.room}. Send your friends the new invite link.`);
            break;
          }
          this.roomCode = env.room;
          this.hostToken = env.hostToken || null;
          this.hostPeerId = env.hostId || this.peerId;
          this.setStatus('LOBBY', `Room ${this.roomCode} created`);
          this.emitLobbySnapshot();
          if (attempt?.settleReady) attempt.settleReady({ roomCode: this.roomCode, role: 'HOST' });
          break;
        }
        case 'room_joined': {
          if (this.probeTimer) {
            clearTimeout(this.probeTimer); // The answer to checkConnection()
            this.probeTimer = null;
            break;
          }
          if (this.reconnecting) {
            if (env.hostId) this.hostPeerId = env.hostId;
            await this.finishReconnect(attempt, Array.isArray(env.peers) ? env.peers : []);
            break;
          }
          this.roomCode = env.room || this.roomCode;
          const peers = Array.isArray(env.peers) ? env.peers : [];
          const explicitHost = typeof env.hostId === 'string' && env.hostId.trim() ? env.hostId.trim() : null;
          if (explicitHost && explicitHost !== this.peerId) {
            this.hostPeerId = explicitHost;
          } else {
            const otherPeers = peers.filter((p) => p && p !== this.peerId);
            this.hostPeerId = !explicitHost && otherPeers.length === 1 ? otherPeers[0] : null;
          }
          if (!this.hostPeerId) {
            const msg = 'Relay did not identify the room host.';
            this.callbacks.onError(msg);
            if (attempt?.settleFail) attempt.settleFail(new Error(msg));
            this.leaveRoom(true);
            this.setStatus('DISCONNECTED', msg);
            break;
          }
          this.setStatus('LOBBY', `Joined room ${this.roomCode}`);
          if (peers.length > 0 && !peers.includes(this.hostPeerId)) this.startWaitingForHost();
          // Send hello directly to the authoritative host (plaintext so host can receive our ECDH public key)
          await this.sendHello();
          if (attempt && !attempt.active) return;
          if (attempt?.settleReady) attempt.settleReady({ roomCode: this.roomCode, role: 'GUEST' });
          break;
        }
        case 'peer_joined': {
          if (this.role === 'HOST' && env.peerId && env.peerId !== this.peerId) {
            if (!this.humanPeers.some((p) => p.peerId === env.peerId)) {
              this.humanPeers.push({
                peerId: env.peerId,
                displayName: `Guest ${this.humanPeers.length}`,
                ready: false,
                isHost: false,
                connected: true
              });
              this.setStatus(this.status, 'Player connected');
              await this.broadcastLobbyState();
            }
          } else if (this.role === 'GUEST' && env.peerId === this.hostPeerId && !this.reconnecting) {
            // The host is back, on a new connection, so both sides need new keys.
            this.peerKeys.delete(this.hostPeerId);
            this.protectedPeers.delete(this.hostPeerId);
            this.stopWaitingForHost();
            this.setStatus(this.status, 'The host is back');
            await this.sendHello();
          }
          break;
        }
        case 'peer_left': {
          const leftId = env.peerId;
          if (!leftId) break;
          this.peerKeys.delete(leftId);
          this.protectedPeers.delete(leftId);
          if (this.role === 'HOST') {
            if (this.status === 'LOBBY') {
              this.humanPeers = this.humanPeers.filter((p) => p.peerId !== leftId);
              this.setStatus(this.status, 'Player left lobby');
              await this.broadcastLobbyState();
            } else {
              const peer = this.humanPeers.find((p) => p.peerId === leftId);
              if (!peer) break; // An old connection whose seat its player has already taken back
              peer.connected = false;
              this.setStatus(this.status, `${peer.displayName} disconnected`);
              this.emitLobbySnapshot();
              this.callbacks.onChat({
                sender: 'Room',
                text: `${peer.displayName} disconnected.`,
                system: true
              });
            }
          } else if (leftId === this.hostPeerId && this.transportMode === TRANSPORT_MODES.RELAY) {
            // A host who leaves on purpose says so first (room_closed). This one may be back in a moment.
            this.startWaitingForHost();
          } else if (leftId === this.hostPeerId && this.status === 'LOBBY') {
            // The host's browser runs every match, so a lobby without its host can't start another one.
            this.closeAfterHostLeft();
          } else if (leftId === this.hostPeerId) {
            this.setStatus(this.status, 'Host disconnected');
            this.callbacks.onError('Host disconnected from the room.');
            this.callbacks.onChat({ sender: 'Room', text: 'Host left the room.', system: true });
          }
          break;
        }
        case 'relay': {
          const fromPeerId = env.peerId;
          if (!fromPeerId || fromPeerId === this.peerId) break;
          // One at a time per peer: decryption finishes out of order, and a message that follows the key
          // exchange can't be read until the key is in place.
          const queues = this.inboundQueues;
          const opSeq = this._connectSeq;
          const handled = (queues.get(fromPeerId) || Promise.resolve()).then(async () => {
            if (opSeq !== this._connectSeq || (attempt && !attempt.active)) return null;
            const payload = await this.decryptFromPeer(fromPeerId, env.payload);
            if (opSeq !== this._connectSeq || (attempt && !attempt.active)) return null;
            if (!payload || !payload.kind) return null;
            const done = this.handleAppMessage(fromPeerId, payload);
            // Only the key exchange holds up what follows; a slow game action doesn't.
            if (payload.kind === 'hello' || payload.kind === 'host_welcome') await done;
            return { done };
          });
          queues.set(fromPeerId, handled.catch(() => null));
          await (await handled)?.done;
          break;
        }
        case 'error': {
          const msg = env.error || 'Relay server returned an error.';
          if (msg === HOST_ELSEWHERE_ERROR) {
            this.leaveRoom(true);
            this.setStatus('DISCONNECTED', 'This room is open on another page.');
            this.callbacks.onError('You opened this room on another page, so this one has stopped.');
            break;
          }
          if (this.probeTimer) break; // checkConnection() decides by itself
          if (this.reconnecting) {
            if (this.role === 'HOST' && this.hostToken && /room (not found|expired)/i.test(msg)) {
              this.sendEnvelope({ type: 'create_room', room: this.roomCode, peerId: this.peerId, hostToken: this.hostToken });
            } else {
              attempt?.fail?.();
            }
            break;
          }
          this.callbacks.onError(msg);
          if (attempt?.settleFail) attempt.settleFail(new Error(msg));
          break;
        }
      }
    }

    async handleAppMessage(fromPeerId, msg) {
      if (this.role === 'HOST') {
        await this.handleHostMessage(fromPeerId, msg);
      } else {
        await this.handleGuestMessage(fromPeerId, msg);
      }
    }

    async handleHostMessage(fromPeerId, msg) {
      switch (msg.kind) {
        case 'hello': {
          // A peer says hello once per connection. A second one could only replace its key or name.
          if (this.protectedPeers.has(fromPeerId)) return;
          const cleanName = String(msg.displayName || 'Guest').trim().slice(0, 24) || 'Guest';
          let peer = this.humanPeers.find((p) => p.peerId === fromPeerId);
          if (!peer) {
            peer = { peerId: fromPeerId, displayName: cleanName, ready: false, isHost: false, connected: true };
            this.humanPeers.push(peer);
          } else {
            peer.displayName = cleanName;
            peer.connected = true;
          }
          // Our public key goes out the moment our copy of the shared key is ready: everything sent before
          // it is plaintext the guest still accepts, and everything after it is encrypted.
          let welcomed = null;
          const sendWelcome = () => {
            welcomed = this.sendRelay(fromPeerId, {
              kind: 'host_welcome',
              hostPeerId: this.peerId,
              hostName: this.displayName,
              pubKeyJwk: this.publicKeyJwk
            }, false);
          };
          if (msg.pubKeyJwk) {
            await this.derivePeerKey(fromPeerId, msg.pubKeyJwk, sendWelcome);
          }
          if (!welcomed) sendWelcome();
          await welcomed;
          this.setStatus(this.status, `${cleanName} joined`);
          await this.broadcastLobbyState();
          break;
        }
        case 'reclaim_seat': {
          await this.reclaimSeat(fromPeerId, msg.seatToken);
          break;
        }
        case 'set_ready': {
          const peer = this.humanPeers.find((p) => p.peerId === fromPeerId);
          if (peer) {
            peer.ready = Boolean(msg.ready);
            await this.broadcastLobbyState();
          }
          break;
        }
        case 'seat_action': {
          if (this.status !== 'IN_MATCH') return;
          const seat = this.matchSeats.find((s) => s.peerId === fromPeerId && s.kind === 'HUMAN');
          if (!seat) {
            await this.sendRelay(fromPeerId, { kind: 'action_rejected', reason: 'You are not assigned to an active seat.' });
            return;
          }
          const result = await this.callbacks.onHostSeatAction(seat.seatIndex, msg.action || {});
          if (!result || !result.ok) {
            await this.sendRelay(fromPeerId, {
              kind: 'action_rejected',
              reason: result?.error || 'Action rejected by host.'
            });
          } else {
            await this.broadcastAllSeatStates(result.message || null);
          }
          break;
        }
        case 'request_sync': {
          if (this.status === 'IN_MATCH') {
            const seat = this.matchSeats.find((s) => s.peerId === fromPeerId);
            if (seat) await this.syncSeatToGuest(seat);
          } else {
            await this.broadcastLobbyState();
          }
          break;
        }
        case 'chat': {
          const peer = this.humanPeers.find((p) => p.peerId === fromPeerId);
          const entry = {
            sender: peer?.displayName || 'Guest',
            text: String(msg.text || '').trim().slice(0, 200),
            ts: Date.now()
          };
          if (!entry.text) return;
          this.chatLog.push(entry);
          this.callbacks.onChat(entry);
          // Relay chat to other guests
          for (const p of this.humanPeers) {
            if (!p.isHost && p.peerId !== fromPeerId && p.connected) {
              await this.sendRelay(p.peerId, { kind: 'chat', sender: entry.sender, text: entry.text });
            }
          }
          break;
        }
        case 'reaction': {
          const peer = this.humanPeers.find((p) => p.peerId === fromPeerId);
          const ev = {
            sender: peer?.displayName || 'Guest',
            emoji: String(msg.emoji || '👏').slice(0, 8),
            label: String(msg.label || '').slice(0, 32)
          };
          this.callbacks.onReaction(ev);
          for (const p of this.humanPeers) {
            if (!p.isHost && p.peerId !== fromPeerId && p.connected) {
              await this.sendRelay(p.peerId, { kind: 'reaction', ...ev });
            }
          }
          break;
        }
      }
    }

    async handleGuestMessage(fromPeerId, msg) {
      // Strictly reject any host-only control or game-state message from non-host peers.
      if (!this.hostPeerId || fromPeerId !== this.hostPeerId) {
        return;
      }
      switch (msg.kind) {
        case 'host_welcome': {
          if (msg.hostPeerId && msg.hostPeerId !== this.hostPeerId) {
            return;
          }
          // The key is agreed once per connection, so nobody can swap it later.
          if (this.protectedPeers.has(this.hostPeerId)) return;
          if (msg.pubKeyJwk) {
            await this.derivePeerKey(this.hostPeerId, msg.pubKeyJwk);
          }
          this.hostWelcome?.arrived();
          this.setStatus(this.status, `Connected to ${msg.hostName || 'Host'}`);
          // Sent only now, so the token travels encrypted.
          const seatToken = this.seatTokenStore.get(this.roomCode);
          if (this.status === 'IN_MATCH') this.awaitSeat();
          if (seatToken) {
            await this.sendRelay(this.hostPeerId, { kind: 'reclaim_seat', seatToken });
          }
          // The seat may be from a match that is over, while this player waits in the lobby for the next one.
          if (this.guestReady && this.status !== 'IN_MATCH') {
            await this.sendRelay(this.hostPeerId, { kind: 'set_ready', ready: true });
          }
          break;
        }
        case 'room_closed': {
          this.closeAfterHostLeft();
          break;
        }
        case 'lobby_state': {
          this.lobbySnapshot = msg.lobby;
          this.matchConfig = { ...this.matchConfig, ...(msg.lobby?.matchConfig || {}) };
          const me = (msg.lobby?.seats || []).find((s) => s.peerId === this.peerId);
          // During a match the seat comes from the match itself; the roster can list players in another order.
          if (me && this.status !== 'IN_MATCH') this.mySeatIndex = me.seatIndex;
          this.callbacks.onLobbyUpdate(this.getLobbyView());
          break;
        }
        case 'kicked': {
          this.callbacks.onError('You were removed from the lobby by the host.');
          this.leaveRoom();
          break;
        }
        case 'match_started': {
          this.mySeatIndex = typeof msg.seatIndex === 'number' ? msg.seatIndex : this.mySeatIndex;
          this.matchConfig = { ...this.matchConfig, ...(msg.matchConfig || {}) };
          clearTimeout(this.reclaimTimer);
          if (msg.seatToken) this.seatTokenStore.set(this.roomCode, msg.seatToken);
          this.setStatus('IN_MATCH', 'Live match started');
          this.callbacks.onMatchStarted({
            role: 'GUEST',
            seatIndex: this.mySeatIndex,
            matchConfig: this.matchConfig,
            state: msg.state
          });
          if (msg.state) {
            this.callbacks.onStateSync(msg.state, msg.message || null);
          }
          break;
        }
        case 'back_to_lobby': {
          if (this.status !== 'IN_MATCH') return;
          clearTimeout(this.reclaimTimer);
          this.guestReady = false;
          this.setStatus('LOBBY', 'Back in the lobby');
          this.callbacks.onBackToLobby();
          break;
        }
        case 'state_sync': {
          if (typeof msg.seatIndex === 'number') this.mySeatIndex = msg.seatIndex;
          if (this.status !== 'IN_MATCH') {
            this.setStatus('IN_MATCH', 'Synced to live match');
          }
          if (msg.state) {
            this.callbacks.onStateSync(msg.state, msg.message || null);
          }
          break;
        }
        case 'action_rejected': {
          this.callbacks.onError(msg.reason || 'Move rejected by host.');
          break;
        }
        case 'chat': {
          const entry = {
            sender: String(msg.sender || 'Player'),
            text: String(msg.text || '').slice(0, 200),
            ts: Date.now()
          };
          this.chatLog.push(entry);
          this.callbacks.onChat(entry);
          break;
        }
        case 'reaction': {
          this.callbacks.onReaction({
            sender: String(msg.sender || 'Player'),
            emoji: String(msg.emoji || '👏').slice(0, 8),
            label: String(msg.label || '').slice(0, 32)
          });
          break;
        }
      }
    }

    /** After reconnecting mid-match: without the match back soon, it is over and the room is in its lobby. */
    awaitSeat() {
      clearTimeout(this.reclaimTimer);
      this.reclaimTimer = setTimeout(() => {
        if (this.status !== 'IN_MATCH' || this.isWaitingForConnection()) return;
        this.guestReady = false;
        this.setStatus('LOBBY', 'Back in the lobby');
        this.callbacks.onBackToLobby();
      }, this.rejoinTimeoutMs);
      this.reclaimTimer.unref?.();
    }

    buildProjectedSeats() {
      const seats = [];
      const humans = this.humanPeers.filter((h) => h.isHost || h.connected).slice(0, 4);
      for (const h of humans) {
        seats.push({
          seatIndex: seats.length,
          peerId: h.peerId,
          playerId: h.peerId,
          displayName: h.displayName,
          kind: 'HUMAN',
          ready: Boolean(h.ready),
          isHost: Boolean(h.isHost),
          connected: Boolean(h.connected)
        });
      }
      const openSlots = Math.max(0, 4 - seats.length);
      const aiCount = Math.min(this.aiFillCount, openSlots);
      for (let i = 0; i < aiCount; i++) {
        seats.push({
          seatIndex: seats.length,
          peerId: null,
          playerId: `ai-bot-${i + 1}`,
          displayName: `AI Bot ${i + 1} (Lv.${this.matchConfig.aiLevel || 5})`,
          kind: 'AI',
          aiTier: this.matchConfig.aiLevel || 5,
          aiStyle: this.matchConfig.aiStyle || 'BALANCED',
          ready: true,
          isHost: false,
          connected: true
        });
      }
      return seats;
    }

    getLobbyView() {
      const enc = this.getEncryptionSummary();
      if (this.role === 'HOST') {
        const seats = this.buildProjectedSeats();
        return {
          role: 'HOST',
          transportMode: this.transportMode,
          status: this.status,
          roomCode: this.roomCode,
          relayUrl: this.relayUrl,
          inviteUrl: this.buildInviteUrl(),
          activeInviteCode: this.activeInviteCode,
          pendingOfferCount: this.pendingOffers.size,
          webrtcConnected: this.rtcPeers.size > 0,
          matchConfig: { ...this.matchConfig },
          aiFillCount: this.aiFillCount,
          seats,
          canStart: seats.length >= 2,
          encrypted: enc.encrypted,
          encryptionStatus: enc.encryptionStatus,
          safetyCode: this.safetyCode
        };
      }
      const snap = this.lobbySnapshot || {};
      return {
        role: 'GUEST',
        transportMode: this.transportMode,
        status: this.status,
        roomCode: this.roomCode,
        relayUrl: this.relayUrl,
        inviteUrl: this.buildInviteUrl(),
        activeReplyCode: this.activeReplyCode,
        webrtcConnected: Boolean(this.guestRtc?.dc && this.guestRtc.dc.readyState === 'open'),
        matchConfig: { ...(snap.matchConfig || this.matchConfig) },
        aiFillCount: snap.aiFillCount || 0,
        seats: snap.seats || [],
        mySeatIndex: this.mySeatIndex,
        guestReady: this.guestReady,
        canStart: false,
        encrypted: enc.encrypted,
        encryptionStatus: enc.encryptionStatus,
        safetyCode: this.safetyCode
      };
    }

    emitLobbySnapshot() {
      this.callbacks.onLobbyUpdate(this.getLobbyView());
    }

    async broadcastLobbyState() {
      if (this.role !== 'HOST') return;
      const lobby = this.getLobbyView();
      this.callbacks.onLobbyUpdate(lobby);
      for (const peer of this.humanPeers) {
        if (!peer.isHost && peer.connected) {
          await this.sendRelay(peer.peerId, {
            kind: 'lobby_state',
            lobby: {
              roomCode: this.roomCode,
              matchConfig: lobby.matchConfig,
              aiFillCount: lobby.aiFillCount,
              seats: lobby.seats
            }
          });
        }
      }
    }

    async updateMatchConfig(partial) {
      if (this.role !== 'HOST') return;
      const next = { ...this.matchConfig, ...partial };
      if (next.gameMode) next.gameMode = normalizeGameMode(next.gameMode);
      this.matchConfig = next;
      await this.broadcastLobbyState();
    }

    async setAiFillCount(count) {
      if (this.role !== 'HOST') return;
      const maxBots = Math.max(0, 4 - this.connectedHumanCount());
      this.aiFillCount = Math.max(0, Math.min(maxBots, Number(count) || 0));
      await this.broadcastLobbyState();
    }

    async kickPeer(peerId) {
      if (this.role !== 'HOST' || peerId === this.peerId) return;
      await this.sendRelay(peerId, { kind: 'kicked' });
      this._forgetPeer(peerId);
      this.humanPeers = this.humanPeers.filter((p) => p.peerId !== peerId);
      // A removed player can't come back for the seat.
      for (const seat of this.matchSeats) if (seat.peerId === peerId) seat.seatToken = null;
      this.setStatus(this.status, 'Player removed');
      await this.broadcastLobbyState();
    }

    async toggleReady() {
      if (this.role !== 'GUEST' || !this.hostPeerId) return;
      this.guestReady = !this.guestReady;
      await this.sendRelay(this.hostPeerId, { kind: 'set_ready', ready: this.guestReady });
      this.emitLobbySnapshot();
    }

    /**
     * Gives a returning guest the seat it held when its connection dropped. The token was sent only to that
     * guest, so it also takes over from an old connection that the relay hasn't noticed is gone.
     */
    async reclaimSeat(fromPeerId, seatToken) {
      if (!seatToken) return;
      const seat = this.status === 'IN_MATCH' ? this.matchSeats.find((s) => s.seatToken === seatToken) : null;
      const peer = this.humanPeers.find((p) => p.peerId === fromPeerId);
      if (!seat) {
        // The match they left is over. A guest who already waits in the lobby ignores this.
        if (peer) await this.sendRelay(fromPeerId, { kind: 'back_to_lobby' });
        return;
      }
      if (!peer) return;
      if (seat.peerId === fromPeerId) {
        // The same guest after the host's own connection came back: they need the match as it stands now.
        await this.sendMatchStarted(seat, 'Connected again.');
        return;
      }
      const previousPeerId = seat.peerId;
      const previous = this.humanPeers.find((p) => p.peerId === previousPeerId);
      seat.peerId = fromPeerId;
      peer.displayName = seat.displayName;
      peer.ready = true;
      // Keep the roster in seat order, so a rematch seats everyone as before.
      this.humanPeers = this.humanPeers
        .filter((p) => p !== peer)
        .map((p) => (p === previous ? peer : p));
      if (!this.humanPeers.includes(peer)) this.humanPeers.push(peer);
      if (previous?.connected) await this.sendRelay(previousPeerId, { kind: 'kicked' });
      this._forgetPeer(previousPeerId);
      this.setStatus(this.status, `${seat.displayName} is back`);
      this.callbacks.onChat({ sender: 'Room', text: `${seat.displayName} is back.`, system: true });
      await this.sendMatchStarted(seat, 'Welcome back! You have your seat again.');
      await this.broadcastLobbyState();
    }

    _forgetPeer(peerId) {
      const rtcEntry = this.rtcPeers.get(peerId);
      if (rtcEntry) {
        this.rtcPeers.delete(peerId);
        if (rtcEntry.dc) {
          rtcEntry.dc.onmessage = null;
          rtcEntry.dc.onclose = null;
        }
        setTimeout(() => this._closeRtcEntry(rtcEntry), 50);
      }
      this.peerKeys.delete(peerId);
      this.protectedPeers.delete(peerId);
    }

    async sendMatchStarted(seat, message) {
      await this.sendRelay(seat.peerId, {
        kind: 'match_started',
        seatIndex: seat.seatIndex,
        seatToken: seat.seatToken,
        matchConfig: this.matchConfig,
        state: this.callbacks.onHostGetSeatState(seat.seatIndex),
        message
      });
    }

    async startMatch() {
      if (this.role !== 'HOST') throw new Error('Only the room host can start the match.');
      const seats = this.buildProjectedSeats();
      if (seats.length < 2) {
        throw new Error('Need at least 2 players (invite a friend or add an AI bot).');
      }
      for (const seat of seats) {
        if (seat.kind === 'HUMAN' && !seat.isHost) seat.seatToken = randomId('seat') + randomId('');
      }
      const fullConfig = {
        ...this.matchConfig,
        seats: seats.map((s) => ({
          playerId: s.playerId,
          displayName: s.displayName,
          kind: s.kind,
          aiTier: s.aiTier || this.matchConfig.aiLevel || 5,
          aiStyle: s.aiStyle || this.matchConfig.aiStyle || 'BALANCED'
        }))
      };
      const res = await this.callbacks.onHostStartMatch(fullConfig, seats);
      if (!res || !res.ok) {
        throw new Error(res?.error || 'Could not start multiplayer match');
      }
      this.matchSeats = seats;
      // Players who are gone aren't in this match; if they return they join as new guests.
      this.humanPeers = this.humanPeers.filter((p) => p.isHost || p.connected);
      this.setStatus('IN_MATCH', 'Match started');

      // Push per-seat sanitized state to every connected human guest
      for (const seat of this.matchSeats) {
        if (seat.kind === 'HUMAN' && seat.peerId && seat.peerId !== this.peerId) {
          await this.sendMatchStarted(seat, 'Match started!');
        }
      }

      const hostState = this.callbacks.onHostGetSeatState(0);
      this.callbacks.onMatchStarted({
        role: 'HOST',
        seatIndex: 0,
        matchConfig: this.matchConfig,
        state: hostState
      });
      return { ok: true, state: hostState };
    }

    /**
     * Takes everyone from a match back to the room's lobby, still connected, to pick the next one. A guest
     * on a page from before this existed stays on the finished board until that match starts.
     */
    async returnToLobby() {
      if (this.role !== 'HOST' || this.status !== 'IN_MATCH') return;
      this.matchSeats = [];
      // Players who are gone aren't in the lobby; if they return they join as new guests.
      this.humanPeers = this.humanPeers.filter((p) => p.isHost || p.connected);
      for (const peer of this.humanPeers) if (!peer.isHost) peer.ready = false;
      this.setStatus('LOBBY', 'Back in the lobby');
      for (const peer of this.humanPeers) {
        if (!peer.isHost) await this.sendRelay(peer.peerId, { kind: 'back_to_lobby' });
      }
      this.callbacks.onBackToLobby();
      await this.broadcastLobbyState();
    }

    async syncSeatToGuest(seat, message = null) {
      if (this.role !== 'HOST' || !seat.peerId || seat.peerId === this.peerId) return;
      const seatState = this.callbacks.onHostGetSeatState(seat.seatIndex);
      if (!seatState) return;
      await this.sendRelay(seat.peerId, {
        kind: 'state_sync',
        seatIndex: seat.seatIndex,
        state: seatState,
        message
      });
    }

    async broadcastAllSeatStates(message = null) {
      if (this.role !== 'HOST' || this.status !== 'IN_MATCH') return;
      for (const seat of this.matchSeats) {
        const peer = this.humanPeers.find((p) => p.peerId === seat.peerId);
        // Someone who is away gets the match when they are back, under their new key.
        if (seat.kind === 'HUMAN' && seat.peerId && seat.peerId !== this.peerId && peer?.connected !== false) {
          await this.syncSeatToGuest(seat, message);
        }
      }
      const hostState = this.callbacks.onHostGetSeatState(0);
      if (hostState) {
        this.callbacks.onStateSync(hostState, message);
      }
    }

    async sendGuestAction(actionObj) {
      if (this.role !== 'GUEST' || !this.hostPeerId) {
        return { ok: false, error: 'Not connected to room host.' };
      }
      if (this.isWaitingForConnection()) {
        return { ok: false, error: 'Reconnecting. Your move can go out once the room is back.' };
      }
      const sent = await this.sendRelay(this.hostPeerId, {
        kind: 'seat_action',
        action: actionObj
      });
      return sent ? { ok: true } : { ok: false, error: 'Connection lost.' };
    }

    async sendChat(rawText) {
      const text = String(rawText || '').trim().slice(0, 200);
      if (!text || !this.isActive()) return;
      const entry = { sender: this.displayName, text, ts: Date.now() };
      this.chatLog.push(entry);
      this.callbacks.onChat(entry);
      if (this.role === 'HOST') {
        for (const p of this.humanPeers) {
          if (!p.isHost && p.connected) {
            await this.sendRelay(p.peerId, { kind: 'chat', sender: this.displayName, text });
          }
        }
      } else if (this.hostPeerId) {
        await this.sendRelay(this.hostPeerId, { kind: 'chat', text });
      }
    }

    async sendReaction(emoji, label) {
      if (!this.isActive()) return;
      const ev = { sender: this.displayName, emoji, label };
      this.callbacks.onReaction(ev);
      if (this.role === 'HOST') {
        for (const p of this.humanPeers) {
          if (!p.isHost && p.connected) {
            await this.sendRelay(p.peerId, { kind: 'reaction', ...ev });
          }
        }
      } else if (this.hostPeerId) {
        await this.sendRelay(this.hostPeerId, { kind: 'reaction', emoji, label });
      }
    }

    /** Tells the guests that the host is leaving on purpose, on the connection that is about to close. */
    sayRoomClosed(socket) {
      const { roomCode, peerId } = this;
      const guests = this.humanPeers.filter((p) => !p.isHost && p.connected).map((p) => p.peerId);
      const farewells = guests.map((target) => this.encryptForPeer(target, { kind: 'room_closed' })
        .then((payload) => {
          if (socket.readyState === 1) socket.send(JSON.stringify({ type: 'relay', room: roomCode, peerId, target, payload }));
        })
        .catch(() => {}));
      Promise.all(farewells).then(() => socket.close()).catch(() => {});
    }

    leaveRoom(silent = false) {
      this._connectSeq++;
      clearTimeout(this.reconnectTimer);
      clearTimeout(this.probeTimer);
      clearTimeout(this.hostAwayTimer);
      clearTimeout(this.reclaimTimer);
      clearTimeout(this._activeAttempt?.timer);
      this.stopRelayKeepalive();
      if (this.role === 'HOST' && this.isActive() && this.transportMode === TRANSPORT_MODES.RELAY && this.ws?.readyState === 1) {
        const socket = this.ws;
        this.ws = null;
        socket.onopen = null;
        socket.onmessage = null;
        socket.onerror = null;
        socket.onclose = null;
        if (this._activeAttempt?.socket === socket) this._activeAttempt = null;
        this.sayRoomClosed(socket);
      }
      this.cancelActiveAttempt('Connection cancelled');
      if (this.ws) {
        const sock = this.ws;
        this.ws = null;
        try {
          sock.onopen = null;
          sock.onclose = null;
          sock.onerror = null;
          sock.onmessage = null;
          sock.close();
        } catch {}
      }
      if (this.pendingOffers && this.pendingOffers.size > 0) {
        for (const pending of this.pendingOffers.values()) {
          this._closeRtcEntry(pending);
        }
        this.pendingOffers.clear();
      }
      if (this.rtcPeers && this.rtcPeers.size > 0) {
        for (const entry of this.rtcPeers.values()) {
          this._closeRtcEntry(entry);
        }
        this.rtcPeers.clear();
      }
      if (this.guestRtc) {
        this._closeRtcEntry(this.guestRtc);
        this.guestRtc = null;
      }
      if (this.localJoinTimer) {
        clearTimeout(this.localJoinTimer);
        this.localJoinTimer = null;
      }
      if (this.localChannel) {
        const ch = this.localChannel;
        const myId = this.peerId;
        const code = this.roomCode;
        this.localChannel = null;
        try {
          ch.onmessage = null;
          ch.postMessage({ sys: 'peer_left', from: myId, room: code });
        } catch {}
        try {
          ch.close();
        } catch {}
      }
      const prevCb = this.callbacks;
      const prevWsFactory = this.webSocketFactory;
      const prevRtcFactory = this.rtcPeerConnectionFactory;
      const prevBcFactory = this.broadcastChannelFactory;
      const prevIceServers = this.iceServers;
      const prevIceTimeout = this.iceGatherTimeoutMs;
      const prevEnc = this.enableEncryption;
      this.resetState();
      this.callbacks = prevCb;
      this.webSocketFactory = prevWsFactory;
      this.rtcPeerConnectionFactory = prevRtcFactory;
      this.broadcastChannelFactory = prevBcFactory;
      this.iceServers = prevIceServers;
      this.iceGatherTimeoutMs = prevIceTimeout;
      this.enableEncryption = prevEnc;
      if (!silent) {
        this.setStatus('DISCONNECTED', 'Left room');
      }
    }
  }

  CwMultiplayerManager.DEFAULT_RELAY_URL = DEFAULT_RELAY_URL;
  CwMultiplayerManager.DEFAULT_ICE_SERVERS = DEFAULT_ICE_SERVERS;
  CwMultiplayerManager.TRANSPORT_MODES = TRANSPORT_MODES;
  CwMultiplayerManager.MULTIPLAYER_MODES = MULTIPLAYER_MODES;
  CwMultiplayerManager.normalizeGameMode = normalizeGameMode;
  CwMultiplayerManager.encodeSignalToken = encodeSignalToken;
  CwMultiplayerManager.decodeSignalToken = decodeSignalToken;
  CwMultiplayerManager.setMultiplayerModes = (modes) => {
    if (Array.isArray(modes) && modes.length > 0) {
      MULTIPLAYER_MODES = modes.map((m) => normalizeGameMode(m));
      CwMultiplayerManager.MULTIPLAYER_MODES = MULTIPLAYER_MODES;
    }
  };

  root.CwMultiplayerManager = CwMultiplayerManager;
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = {
      CwMultiplayerManager,
      DEFAULT_RELAY_URL,
      DEFAULT_ICE_SERVERS,
      TRANSPORT_MODES,
      MULTIPLAYER_MODES,
      normalizeGameMode,
      encodeSignalToken,
      decodeSignalToken
    };
  }
})(typeof globalThis !== 'undefined' ? globalThis : window);
