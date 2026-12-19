/**
 * Browser Host-Authoritative Multiplayer Client for Competitive Words (Kotlin/Wasm).
 *
 * Connects to the Competitive Words WebSocket signaling/relay server using the exact
 * SignalEnvelope protocol (`create_room`, `join_room`, `relay`, `room_created`,
 * `room_joined`, `peer_joined`, `peer_left`, `error`).
 *
 * Security & Fair-Play Guarantees:
 * - Host runs the authoritative Kotlin/Wasm engine and strictly maps `peerId -> seatIndex`.
 * - Each remote human guest receives ONLY `getStateForSeat(theirSeatIndex)`, so opponent
 *   racks and held items are never transmitted over the wire.
 * - Optional ECDH P-256 + AES-256-GCM end-to-end encryption protects relayed payloads
 *   whenever Web Crypto (`crypto.subtle`) is available.
 */
(function (root) {
  'use strict';

  const DEFAULT_RELAY_URL = 'wss://competitive-words-signaling.fly.dev/ws';

  let MULTIPLAYER_MODES = [
    'STANDARD',
    'ITEM_MODE',
    'FREE_FOR_ALL',
    'FFA_GROWING',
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

  function randomId(prefix) {
    const bytes = new Uint8Array(8);
    if (typeof crypto !== 'undefined' && typeof crypto.getRandomValues === 'function') {
      crypto.getRandomValues(bytes);
    } else {
      for (let i = 0; i < bytes.length; i++) bytes[i] = Math.floor(Math.random() * 256);
    }
    const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
    return `${prefix}-${hex}`;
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

  function subtleCrypto() {
    if (typeof crypto !== 'undefined' && crypto && crypto.subtle) return crypto.subtle;
    return null;
  }

  class CwMultiplayerManager {
    constructor(options = {}) {
      this.webSocketFactory = options.webSocketFactory || ((url) => new WebSocket(url));
      this.enableEncryption = options.enableEncryption !== false;
      this.callbacks = {
        onStatusChange: options.onStatusChange || (() => {}),
        onLobbyUpdate: options.onLobbyUpdate || (() => {}),
        onMatchStarted: options.onMatchStarted || (() => {}),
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
      this.safetyCode = null;
    }

    isActive() {
      return this.status === 'LOBBY' || this.status === 'IN_MATCH';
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

    async derivePeerKey(remotePeerId, remoteJwk) {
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
        return { encrypted: false, encryptionStatus: this.enableEncryption ? 'pending' : 'none' };
      }
      if (this.role === 'GUEST') {
        if (this.hostPeerId && this.peerKeys.has(this.hostPeerId)) {
          return { encrypted: true, encryptionStatus: 'all' };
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
      if (!payload || payload.cwEnc !== 1) return payload;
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
        roomCode: this.roomCode,
        mySeatIndex: this.mySeatIndex,
        safetyCode: this.safetyCode,
        encrypted: enc.encrypted,
        encryptionStatus: enc.encryptionStatus,
        detail
      });
    }

    buildInviteUrl(baseHref) {
      if (!this.roomCode) return '';
      try {
        const href = baseHref || (typeof window !== 'undefined' && window.location ? window.location.href : 'https://senorsunday.github.io/competitive-words/play/');
        const url = new URL(href);
        url.searchParams.set('room', this.roomCode);
        if (this.relayUrl && this.relayUrl !== DEFAULT_RELAY_URL) {
          url.searchParams.set('relay', this.relayUrl);
        } else {
          url.searchParams.delete('relay');
        }
        return url.toString();
      } catch {
        return `?room=${encodeURIComponent(this.roomCode)}`;
      }
    }

    cancelActiveAttempt(reason = 'Connection cancelled') {
      const attempt = this._activeAttempt;
      if (!attempt) return;
      attempt.active = false;
      this._activeAttempt = null;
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
          this.ws = null;
          if (this._activeAttempt === attempt) this._activeAttempt = null;
          settleFail(new Error('WebSocket closed before joining room'));
          attempt.active = false;
          this.setStatus('DISCONNECTED', wasActive ? 'Disconnected from room.' : '');
        };
      });
    }

    sendEnvelope(env) {
      if (!this.ws || this.ws.readyState !== 1) return false;
      this.ws.send(JSON.stringify(env));
      return true;
    }

    async sendRelay(targetPeerId, payloadObj, allowEncryption = true) {
      if (!this.ws || this.ws.readyState !== 1) return false;
      let body = payloadObj;
      if (allowEncryption && targetPeerId) {
        try {
          body = await this.encryptForPeer(targetPeerId, payloadObj);
        } catch (err) {
          this.callbacks.onError(err?.message || 'End-to-end encryption failed.');
          return false;
        }
      }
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
          this.roomCode = env.room;
          this.hostToken = env.hostToken || null;
          this.hostPeerId = env.hostId || this.peerId;
          this.setStatus('LOBBY', `Room ${this.roomCode} created`);
          this.emitLobbySnapshot();
          if (attempt?.settleReady) attempt.settleReady({ roomCode: this.roomCode, role: 'HOST' });
          break;
        }
        case 'room_joined': {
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
          // Send hello directly to the authoritative host (plaintext so host can receive our ECDH public key)
          await this.sendRelay(this.hostPeerId, {
            kind: 'hello',
            displayName: this.displayName,
            pubKeyJwk: this.publicKeyJwk
          }, false);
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
              if (peer) peer.connected = false;
              this.setStatus(this.status, `${peer?.displayName || 'A player'} disconnected`);
              this.emitLobbySnapshot();
              this.callbacks.onChat({
                sender: 'Room',
                text: `${peer?.displayName || 'A player'} disconnected.`,
                system: true
              });
            }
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
          const payload = await this.decryptFromPeer(fromPeerId, env.payload);
          if (attempt && !attempt.active) return;
          if (!payload || !payload.kind) break;
          await this.handleAppMessage(fromPeerId, payload);
          break;
        }
        case 'error': {
          const msg = env.error || 'Relay server returned an error.';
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
          const cleanName = String(msg.displayName || 'Guest').trim().slice(0, 24) || 'Guest';
          let peer = this.humanPeers.find((p) => p.peerId === fromPeerId);
          if (!peer) {
            peer = { peerId: fromPeerId, displayName: cleanName, ready: false, isHost: false, connected: true };
            this.humanPeers.push(peer);
          } else {
            peer.displayName = cleanName;
            peer.connected = true;
          }
          // Send host hello + public key back before deriving E2E key
          await this.sendRelay(fromPeerId, {
            kind: 'host_welcome',
            hostPeerId: this.peerId,
            hostName: this.displayName,
            pubKeyJwk: this.publicKeyJwk
          }, false);
          if (msg.pubKeyJwk) {
            await this.derivePeerKey(fromPeerId, msg.pubKeyJwk);
          }
          this.setStatus(this.status, `${cleanName} joined`);
          await this.broadcastLobbyState();
          // If match already started and peer is returning, resync their seat
          if (this.status === 'IN_MATCH') {
            const seat = this.matchSeats.find((s) => s.peerId === fromPeerId);
            if (seat) {
              await this.syncSeatToGuest(seat);
            }
          }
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
          if (msg.pubKeyJwk) {
            await this.derivePeerKey(this.hostPeerId, msg.pubKeyJwk);
          }
          this.setStatus(this.status, `Connected to ${msg.hostName || 'Host'}`);
          break;
        }
        case 'lobby_state': {
          this.lobbySnapshot = msg.lobby;
          this.matchConfig = { ...this.matchConfig, ...(msg.lobby?.matchConfig || {}) };
          const me = (msg.lobby?.seats || []).find((s) => s.peerId === this.peerId);
          if (me) this.mySeatIndex = me.seatIndex;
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

    buildProjectedSeats() {
      const seats = [];
      const humans = this.humanPeers.slice(0, 4);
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
          status: this.status,
          roomCode: this.roomCode,
          relayUrl: this.relayUrl,
          inviteUrl: this.buildInviteUrl(),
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
        status: this.status,
        roomCode: this.roomCode,
        relayUrl: this.relayUrl,
        inviteUrl: this.buildInviteUrl(),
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
      const maxBots = Math.max(0, 4 - this.humanPeers.length);
      this.aiFillCount = Math.max(0, Math.min(maxBots, Number(count) || 0));
      await this.broadcastLobbyState();
    }

    async kickPeer(peerId) {
      if (this.role !== 'HOST' || peerId === this.peerId) return;
      await this.sendRelay(peerId, { kind: 'kicked' });
      this.humanPeers = this.humanPeers.filter((p) => p.peerId !== peerId);
      this.peerKeys.delete(peerId);
      this.protectedPeers.delete(peerId);
      this.setStatus(this.status, 'Player removed');
      await this.broadcastLobbyState();
    }

    async toggleReady() {
      if (this.role !== 'GUEST' || !this.hostPeerId) return;
      this.guestReady = !this.guestReady;
      await this.sendRelay(this.hostPeerId, { kind: 'set_ready', ready: this.guestReady });
      this.emitLobbySnapshot();
    }

    async startMatch() {
      if (this.role !== 'HOST') throw new Error('Only the room host can start the match.');
      const seats = this.buildProjectedSeats();
      if (seats.length < 2) {
        throw new Error('Need at least 2 players (invite a friend or add an AI bot).');
      }
      this.matchSeats = seats;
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
      this.setStatus('IN_MATCH', 'Match started');

      // Push per-seat sanitized state to every connected human guest
      for (const seat of this.matchSeats) {
        if (seat.kind === 'HUMAN' && seat.peerId && seat.peerId !== this.peerId) {
          const seatState = this.callbacks.onHostGetSeatState(seat.seatIndex);
          await this.sendRelay(seat.peerId, {
            kind: 'match_started',
            seatIndex: seat.seatIndex,
            matchConfig: this.matchConfig,
            state: seatState,
            message: 'Match started!'
          });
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
        if (seat.kind === 'HUMAN' && seat.peerId && seat.peerId !== this.peerId) {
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

    leaveRoom(silent = false) {
      this._connectSeq++;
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
      const prevCb = this.callbacks;
      const prevFactory = this.webSocketFactory;
      const prevEnc = this.enableEncryption;
      this.resetState();
      this.callbacks = prevCb;
      this.webSocketFactory = prevFactory;
      this.enableEncryption = prevEnc;
      if (!silent) {
        this.setStatus('DISCONNECTED', 'Left room');
      }
    }
  }

  CwMultiplayerManager.DEFAULT_RELAY_URL = DEFAULT_RELAY_URL;
  CwMultiplayerManager.MULTIPLAYER_MODES = MULTIPLAYER_MODES;
  CwMultiplayerManager.normalizeGameMode = normalizeGameMode;
  CwMultiplayerManager.setMultiplayerModes = (modes) => {
    if (Array.isArray(modes) && modes.length > 0) {
      MULTIPLAYER_MODES = modes.map((m) => normalizeGameMode(m));
      CwMultiplayerManager.MULTIPLAYER_MODES = MULTIPLAYER_MODES;
    }
  };

  root.CwMultiplayerManager = CwMultiplayerManager;
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = { CwMultiplayerManager, DEFAULT_RELAY_URL, MULTIPLAYER_MODES, normalizeGameMode };
  }
})(typeof globalThis !== 'undefined' ? globalThis : window);
