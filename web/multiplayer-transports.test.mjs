import assert from 'node:assert/strict';
import fs from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';
import zlib from 'node:zlib';

import './build/compileSync/wasmJs/main/productionExecutable/kotlin/competitive-words-wasm.mjs';

const require = createRequire(import.meta.url);
const {
  CwMultiplayerManager,
  TRANSPORT_MODES,
  encodeSignalToken,
  decodeSignalToken
} = require('./src/wasmJsMain/resources/multiplayer.js');

const wasm = globalThis.cwWasm;
assert.ok(wasm, 'Expected globalThis.cwWasm to be initialized');

function callJson(fn, ...args) {
  return JSON.parse(fn(...args));
}

function loadBundledEnglishLexicon() {
  const bytes = fs.readFileSync('app/src/main/assets/lexicons/en-open.lex');
  const text = zlib.gunzipSync(bytes).toString('utf8');
  const res = callJson(wasm.loadLexicon, 'en', 'English (Open)', text);
  assert.equal(res.ok, true);
}

// ---- In-memory BroadcastChannel mock ----
class FakeBroadcastBus {
  constructor() {
    this.channels = new Map(); // name -> Set<FakeBroadcastChannel>
  }
  factory() {
    const bus = this;
    return (name) => new FakeBroadcastChannel(bus, name);
  }
}

class FakeBroadcastChannel {
  constructor(bus, name) {
    this._bus = bus;
    this.name = name;
    this.onmessage = null;
    this.closed = false;
    if (!bus.channels.has(name)) bus.channels.set(name, new Set());
    bus.channels.get(name).add(this);
  }
  postMessage(data) {
    if (this.closed) return;
    const peers = this._bus.channels.get(this.name);
    if (!peers) return;
    const clone = JSON.parse(JSON.stringify(data));
    for (const peer of Array.from(peers)) {
      if (peer === this || peer.closed) continue;
      queueMicrotask(() => {
        if (!peer.closed && typeof peer.onmessage === 'function') {
          peer.onmessage({ data: clone });
        }
      });
    }
  }
  close() {
    this.closed = true;
    const peers = this._bus.channels.get(this.name);
    if (peers) peers.delete(this);
  }
}

// ---- In-memory RTCPeerConnection + RTCDataChannel mock ----
class FakeRtcNetwork {
  constructor() {
    this.offers = new Map(); // offerSdp -> { pc, dc }
    this.answers = new Map(); // answerSdp -> { pc, dc }
    this.counter = 0;
  }
  factory() {
    const net = this;
    return (cfg) => new FakeRtcPeerConnection(net, cfg);
  }
}

class FakeRtcDataChannel {
  constructor(label) {
    this.label = label;
    this.readyState = 'connecting';
    this.peer = null;
    this.onopen = null;
    this.onmessage = null;
    this.onclose = null;
    this.onerror = null;
  }
  _link(other) {
    this.peer = other;
    other.peer = this;
    this.readyState = 'open';
    other.readyState = 'open';
    queueMicrotask(() => {
      if (this.readyState === 'open' && typeof this.onopen === 'function') this.onopen();
      if (other.readyState === 'open' && typeof other.onopen === 'function') other.onopen();
    });
  }
  send(data) {
    if (this.readyState !== 'open' || !this.peer || this.peer.readyState !== 'open') {
      throw new Error('DataChannel is not open');
    }
    const target = this.peer;
    queueMicrotask(() => {
      if (target.readyState === 'open' && typeof target.onmessage === 'function') {
        target.onmessage({ data });
      }
    });
  }
  close() {
    if (this.readyState === 'closed') return;
    this.readyState = 'closed';
    const other = this.peer;
    this.peer = null;
    if (typeof this.onclose === 'function') this.onclose();
    if (other && other.readyState !== 'closed') {
      other.readyState = 'closed';
      other.peer = null;
      queueMicrotask(() => {
        if (typeof other.onclose === 'function') other.onclose();
      });
    }
  }
}

class FakeRtcPeerConnection {
  constructor(net, cfg) {
    this._net = net;
    this.config = cfg;
    this.iceGatheringState = 'new';
    this.connectionState = 'new';
    this.localDescription = null;
    this.remoteDescription = null;
    this.ondatachannel = null;
    this.onconnectionstatechange = null;
    this.onicecandidate = null;
    this.onicegatheringstatechange = null;
    this._listeners = new Map();
    this._dc = null;
    this._offerSdp = null;
  }
  addEventListener(type, fn) {
    if (!this._listeners.has(type)) this._listeners.set(type, new Set());
    this._listeners.get(type).add(fn);
  }
  removeEventListener(type, fn) {
    this._listeners.get(type)?.delete(fn);
  }
  _emit(type, ev) {
    const handler = this[`on${type}`];
    if (typeof handler === 'function') handler(ev);
    for (const fn of this._listeners.get(type) || []) fn(ev);
  }
  createDataChannel(label) {
    this._dc = new FakeRtcDataChannel(label);
    return this._dc;
  }
  async createOffer() {
    const id = ++this._net.counter;
    return { type: 'offer', sdp: `v=0\r\no=- ${id} 2 IN IP4 127.0.0.1\r\ns=cw-offer-${id}\r\n` };
  }
  async createAnswer() {
    const id = ++this._net.counter;
    return { type: 'answer', sdp: `v=0\r\no=- ${id} 2 IN IP4 127.0.0.1\r\ns=cw-answer-${id}\r\n` };
  }
  async setLocalDescription(desc) {
    this.localDescription = desc;
    if (desc.type === 'offer') {
      this._offerSdp = desc.sdp;
      this._net.offers.set(desc.sdp, { pc: this, dc: this._dc });
    } else if (desc.type === 'answer') {
      this._net.answers.set(desc.sdp, { pc: this, offerSdp: this.remoteDescription?.sdp });
    }
    queueMicrotask(() => {
      this.iceGatheringState = 'complete';
      this._emit('icegatheringstatechange', {});
      this._emit('icecandidate', { candidate: null });
    });
  }
  async setRemoteDescription(desc) {
    this.remoteDescription = desc;
    if (desc.type === 'answer') {
      const guestRecord = this._net.answers.get(desc.sdp);
      if (!guestRecord) throw new Error('Unknown remote answer SDP');
      const guestPc = guestRecord.pc;
      const guestDc = new FakeRtcDataChannel(this._dc?.label || 'cw-game');
      guestPc._dc = guestDc;
      this.connectionState = 'connected';
      guestPc.connectionState = 'connected';
      queueMicrotask(() => {
        if (typeof guestPc.ondatachannel === 'function') {
          guestPc.ondatachannel({ channel: guestDc });
        }
        this._dc._link(guestDc);
      });
    }
  }
  close() {
    if (this.connectionState === 'closed') return;
    this.connectionState = 'closed';
    if (this._dc) this._dc.close();
  }
}

async function waitFor(predicate, tries = 80) {
  for (let i = 0; i < tries; i++) {
    if (predicate()) return true;
    await new Promise((r) => setTimeout(r, 15));
  }
  return predicate();
}

test('Signal token codec round-trips CWW1 compressed and CWW0 uncompressed tokens and rejects malformed input', async () => {
  const sample = {
    v: 1,
    kind: 'offer',
    room: 'K7M9PQ',
    peerId: 'web-abcdef0123456789',
    hostName: 'HostPlayer',
    slot: 'slot-1234567',
    sdp: 'v=0\r\no=- 12345 2 IN IP4 127.0.0.1\r\na=candidate:1 1 UDP 2122252543 192.0.2.1 54321 typ host\r\n'
  };
  const encoded = await encodeSignalToken(sample);
  assert.match(encoded, /^CWW1:[A-Za-z0-9_-]+$/);
  const decoded = await decodeSignalToken(encoded);
  assert.deepEqual(decoded, sample);

  // Whitespace / line-wrapped paste tolerance
  const wrapped = `${encoded.slice(0, 24)}\n  ${encoded.slice(24)}  `;
  assert.deepEqual(await decodeSignalToken(wrapped), sample);

  // Uncompressed CWW0 fallback compatibility
  const b64url = Buffer.from(JSON.stringify(sample), 'utf8').toString('base64url');
  assert.deepEqual(await decodeSignalToken(`CWW0:${b64url}`), sample);

  // Reject invalid / truncated / missing-field tokens
  await assert.rejects(() => decodeSignalToken(''), /Paste a valid/);
  await assert.rejects(() => decodeSignalToken('NOTATOKEN:123'), /Invalid direct P2P code/);
  await assert.rejects(() => decodeSignalToken('CWW0:!!!bad!!!'), /Invalid direct P2P code/);
  const incomplete = Buffer.from(JSON.stringify({ v: 1, kind: 'offer' }), 'utf8').toString('base64url');
  await assert.rejects(() => decodeSignalToken(`CWW0:${incomplete}`), /missing required WebRTC session fields/);
});

test('Direct P2P WebRTC transport: offer/reply handshake, lobby sync, authoritative match start, rack privacy, guest action, chat & disconnect', async () => {
  callJson(wasm.init, 20261220);
  loadBundledEnglishLexicon();

  const rtcNet = new FakeRtcNetwork();
  let hostState = null;
  let guestState = null;
  const hostChats = [];
  const guestChats = [];
  const hostErrors = [];
  const guestErrors = [];

  const host = new CwMultiplayerManager({
    rtcPeerConnectionFactory: rtcNet.factory(),
    iceGatherTimeoutMs: 500,
    onHostStartMatch: async (fullConfig) => {
      const cfg = {
        gameMode: fullConfig.gameMode,
        preset: fullConfig.preset,
        language: fullConfig.language,
        seats: fullConfig.seats,
        seed: 2026
      };
      const res = callJson(wasm.startMode, JSON.stringify(cfg));
      return { ok: Boolean(res.ok), error: res.error };
    },
    onHostGetSeatState: (seatIndex) => {
      const res = callJson(wasm.getStateForSeat, seatIndex);
      return res.ok ? res.state : null;
    },
    onHostSeatAction: async (seatIndex, actionObj) => {
      return callJson(wasm.applySeatAction, seatIndex, JSON.stringify(actionObj));
    },
    onMatchStarted: ({ state }) => { hostState = state; },
    onStateSync: (state) => { hostState = state; },
    onChat: (entry) => hostChats.push(entry),
    onError: (e) => hostErrors.push(e)
  });

  const guest = new CwMultiplayerManager({
    rtcPeerConnectionFactory: rtcNet.factory(),
    iceGatherTimeoutMs: 500,
    onMatchStarted: ({ state }) => { guestState = state; },
    onStateSync: (state) => { guestState = state; },
    onChat: (entry) => guestChats.push(entry),
    onError: (e) => guestErrors.push(e)
  });

  // 1. Host creates Direct P2P room & gets initial CWW1 invite
  const hosted = await host.hostDirectWebRtc({
    displayName: 'AliceHost',
    matchConfig: { gameMode: 'STANDARD', preset: 'STANDARD', language: 'en' }
  });
  assert.equal(host.transportMode, TRANSPORT_MODES.WEBRTC);
  assert.match(hosted.roomCode, /^[A-Z0-9]{6}$/);
  assert.match(hosted.inviteCode, /^CWW1:/);
  assert.equal(host.buildInviteUrl(), '');

  // Wrong token type rejected by host
  await assert.rejects(() => host.acceptDirectReply(hosted.inviteCode), /Expected a guest reply code/);

  // 2. Guest pastes invite code -> gets CWW1 reply code
  const joined = await guest.joinDirectWebRtc({
    inviteCode: hosted.inviteCode,
    displayName: 'BobGuest'
  });
  assert.equal(guest.transportMode, TRANSPORT_MODES.WEBRTC);
  assert.equal(joined.roomCode, hosted.roomCode);
  assert.match(joined.replyCode, /^CWW1:/);

  // 3. Host accepts guest reply -> DataChannel opens, hello/host_welcome/ECDH + lobby sync complete
  const accepted = await host.acceptDirectReply(joined.replyCode);
  assert.equal(accepted.ok, true);
  assert.equal(accepted.guestName, 'BobGuest');

  const synced = await waitFor(() =>
    host.getLobbyView().seats.length === 2 &&
    guest.getLobbyView().seats.length === 2 &&
    guest.getLobbyView().webrtcConnected === true
  );
  assert.equal(synced, true, 'Host and guest should sync 2-player lobby over WebRTC DataChannel');
  assert.equal(host.getLobbyView().encrypted, true);
  assert.equal(guest.getLobbyView().encrypted, true);

  // Guest toggles ready -> host sees ready state
  await guest.toggleReady();
  const readySynced = await waitFor(() => host.getLobbyView().seats[1]?.ready === true);
  assert.equal(readySynced, true);

  // 4. Host starts match -> both receive sanitized per-seat states with distinct racks
  await host.startMatch();
  const matchReady = await waitFor(() => Boolean(hostState) && Boolean(guestState));
  assert.equal(matchReady, true);
  assert.equal(hostState.visibleRackSeat, 0);
  assert.equal(guestState.visibleRackSeat, 1);
  const hostRackIds = new Set(hostState.rack.map((t) => t.id));
  for (const tile of guestState.rack) {
    assert.equal(hostRackIds.has(tile.id), false, 'Guest rack tiles must never overlap host rack tiles');
  }

  // 5. Turn enforcement: Host plays a legal hint move, then Guest passes over WebRTC DataChannel
  const hintRes = callJson(wasm.suggestHint, 1000);
  assert.equal(hintRes.ok, true);
  assert.equal(hintRes.found, true);
  assert.ok(hintRes.placements?.length > 0);
  const hostMoveRes = callJson(wasm.applySeatAction, 0, JSON.stringify({
    type: 'PLAY',
    placements: hintRes.placements
  }));
  assert.equal(hostMoveRes.ok, true);
  await host.broadcastAllSeatStates('AliceHost played opening move');

  const guestTurn = await waitFor(() => guestState.activeSeatIndex === 1 && guestState.turnNumber === 2);
  assert.equal(guestTurn, true);

  const guestPassRes = await guest.sendGuestAction({ type: 'PASS' });
  assert.equal(guestPassRes.ok, true);
  const hostTurnAgain = await waitFor(() => hostState.activeSeatIndex === 0 && hostState.turnNumber === 3);
  assert.equal(hostTurnAgain, true);

  // 6. Chat over WebRTC DataChannel
  await guest.sendChat('Nice opening word!');
  const chatDelivered = await waitFor(() => hostChats.some((c) => c.text === 'Nice opening word!' && c.sender === 'BobGuest'));
  assert.equal(chatDelivered, true);

  // 7. Disconnect cleanup
  guest.leaveRoom();
  const disconnected = await waitFor(() => host.humanPeers.find((p) => p.displayName === 'BobGuest')?.connected === false);
  assert.equal(disconnected, true);
  host.leaveRoom();
  assert.equal(host.status, 'DISCONNECTED');
  assert.equal(hostErrors.length, 0);
  assert.equal(guestErrors.length, 0);
});

test('Same-Browser Local Tab (BroadcastChannel) transport: host/join, ?localroom= invite URL, lobby sync, match play & timeout', async () => {
  callJson(wasm.init, 20261221);
  loadBundledEnglishLexicon();

  const bus = new FakeBroadcastBus();
  let hostState = null;
  let guestState = null;
  const hostChats = [];

  const host = new CwMultiplayerManager({
    broadcastChannelFactory: bus.factory(),
    onHostStartMatch: async (fullConfig) => {
      const res = callJson(wasm.startMode, JSON.stringify({
        gameMode: fullConfig.gameMode,
        preset: fullConfig.preset,
        language: fullConfig.language,
        seats: fullConfig.seats
      }));
      return { ok: Boolean(res.ok), error: res.error };
    },
    onHostGetSeatState: (seatIndex) => {
      const res = callJson(wasm.getStateForSeat, seatIndex);
      return res.ok ? res.state : null;
    },
    onHostSeatAction: async (seatIndex, actionObj) => {
      return callJson(wasm.applySeatAction, seatIndex, JSON.stringify(actionObj));
    },
    onMatchStarted: ({ state }) => { hostState = state; },
    onStateSync: (state) => { hostState = state; },
    onChat: (entry) => hostChats.push(entry)
  });

  const guest = new CwMultiplayerManager({
    broadcastChannelFactory: bus.factory(),
    onMatchStarted: ({ state }) => { guestState = state; },
    onStateSync: (state) => { guestState = state; }
  });

  // 1. Host creates local tab room -> generates ?localroom=XXXXXX invite URL
  const hosted = await host.hostLocalTabRoom({
    displayName: 'TabHost',
    matchConfig: { gameMode: 'STANDARD', preset: 'STANDARD', language: 'en' }
  });
  assert.equal(host.transportMode, TRANSPORT_MODES.LOCAL_TAB);
  assert.match(hosted.roomCode, /^[A-Z0-9]{6}$/);
  const inviteParsed = new URL(hosted.inviteUrl);
  assert.equal(inviteParsed.searchParams.get('localroom'), hosted.roomCode);
  assert.equal(inviteParsed.searchParams.has('room'), false);

  // 2. Guest joins same local room over BroadcastChannel
  const joined = await guest.joinLocalTabRoom({
    roomCode: hosted.roomCode,
    displayName: 'TabGuest',
    timeoutMs: 1000
  });
  assert.equal(joined.roomCode, hosted.roomCode);
  assert.equal(guest.transportMode, TRANSPORT_MODES.LOCAL_TAB);

  const lobbySynced = await waitFor(() =>
    host.getLobbyView().seats.length === 2 &&
    guest.getLobbyView().seats.length === 2
  );
  assert.equal(lobbySynced, true);

  // 3. Host starts match -> per-seat state delivered to both tabs
  await host.startMatch();
  const started = await waitFor(() => Boolean(hostState) && Boolean(guestState));
  assert.equal(started, true);
  assert.equal(hostState.visibleRackSeat, 0);
  assert.equal(guestState.visibleRackSeat, 1);

  // 4. Host passes, then Guest passes over BroadcastChannel
  const hostPass = callJson(wasm.applySeatAction, 0, JSON.stringify({ type: 'PASS' }));
  assert.equal(hostPass.ok, true);
  await host.broadcastAllSeatStates('TabHost passed');

  const guestTurn = await waitFor(() => guestState.activeSeatIndex === 1 && guestState.turnNumber === 2);
  assert.equal(guestTurn, true);

  const guestPass = await guest.sendGuestAction({ type: 'PASS' });
  assert.equal(guestPass.ok, true);
  const backToHost = await waitFor(() => hostState.activeSeatIndex === 0 && hostState.turnNumber === 3);
  assert.equal(backToHost, true);

  // 5. Leave notifies host & cleans up BroadcastChannel
  guest.leaveRoom();
  const leftNotified = await waitFor(() => host.humanPeers.find((p) => p.displayName === 'TabGuest')?.connected === false);
  assert.equal(leftNotified, true);
  host.leaveRoom();

  // 6. Joining a non-existent local room times out cleanly with descriptive error
  const lonelyGuest = new CwMultiplayerManager({ broadcastChannelFactory: bus.factory() });
  await assert.rejects(
    () => lonelyGuest.joinLocalTabRoom({ roomCode: 'NOHOST', displayName: 'Solo', timeoutMs: 350 }),
    /No local host tab found for room NOHOST/
  );
  assert.equal(lonelyGuest.status, 'DISCONNECTED');
});

test('Direct P2P WebRTC security & stability: rejects non-relay envelopes on DataChannel and isolates stale setup catch cleanup', async () => {
  const rtcNet = new FakeRtcNetwork();
  const bus = new FakeBroadcastBus();
  const hostStatuses = [];
  const host = new CwMultiplayerManager({
    rtcPeerConnectionFactory: rtcNet.factory(),
    broadcastChannelFactory: bus.factory(),
    iceGatherTimeoutMs: 500,
    onStatusChange: (s) => hostStatuses.push(s),
    onHostStartMatch: async () => ({ ok: true }),
    onHostGetSeatState: (seatIndex) => ({ visibleRackSeat: seatIndex, rack: [] })
  });
  const guest = new CwMultiplayerManager({
    rtcPeerConnectionFactory: rtcNet.factory(),
    iceGatherTimeoutMs: 500
  });

  const hosted = await host.hostDirectWebRtc({ displayName: 'SecHost' });
  const joined = await guest.joinDirectWebRtc({ inviteCode: hosted.inviteCode, displayName: 'SecGuest' });
  await host.acceptDirectReply(joined.replyCode);
  const synced = await waitFor(() => host.getLobbyView().seats.length === 2);
  assert.equal(synced, true);
  await host.startMatch();
  assert.equal(host.status, 'IN_MATCH');

  // Spoofed transport lifecycle frame (room_created) over guest DataChannel must be ignored by host
  guest.guestRtc.dc.send(JSON.stringify({ type: 'room_created', room: 'HIJACK', hostId: guest.peerId }));
  await new Promise((r) => setTimeout(r, 40));
  assert.equal(host.status, 'IN_MATCH', 'Host must stay IN_MATCH when guest sends spoofed room_created frame');
  assert.equal(host.roomCode, hosted.roomCode, 'Host roomCode must not be overwritten by DataChannel lifecycle frame');

  host.leaveRoom();
  guest.leaveRoom();

  // Stale WebRTC host setup failing after user switches to a Local Tab room must NOT tear down the new Local Tab room
  let releaseOffer;
  const slowRtcHost = new CwMultiplayerManager({
    broadcastChannelFactory: bus.factory(),
    rtcPeerConnectionFactory: () => ({
      iceGatheringState: 'complete',
      createDataChannel: () => ({ close() {} }),
      createOffer: () => new Promise((_, reject) => { releaseOffer = reject; }),
      setLocalDescription: async () => {},
      close() {}
    })
  });
  const pendingRtcPromise = slowRtcHost.hostDirectWebRtc({ displayName: 'SlowHost' });
  // Wait a tick for createOffer to be invoked
  await waitFor(() => typeof releaseOffer === 'function');
  const localHosted = await slowRtcHost.hostLocalTabRoom({ displayName: 'NewLocalHost' });
  assert.equal(slowRtcHost.transportMode, TRANSPORT_MODES.LOCAL_TAB);
  assert.equal(slowRtcHost.status, 'LOBBY');

  // Now fail the superseded WebRTC setup
  releaseOffer(new Error('ICE failed'));
  await assert.rejects(() => pendingRtcPromise, /ICE failed/);
  assert.equal(slowRtcHost.transportMode, TRANSPORT_MODES.LOCAL_TAB, 'Superseded WebRTC setup catch must not reset active Local Tab room');
  assert.equal(slowRtcHost.status, 'LOBBY');
  assert.equal(slowRtcHost.roomCode, localHosted.roomCode);
  slowRtcHost.leaveRoom();
});

test('Direct P2P guest security & stability: guest DataChannel ignores spoofed lifecycle frames and stale joinDirectWebRtc rejection preserves active Local Tab room', async () => {
  const rtcNet = new FakeRtcNetwork();
  const bus = new FakeBroadcastBus();
  let guestError = null;
  const host = new CwMultiplayerManager({
    rtcPeerConnectionFactory: rtcNet.factory(),
    iceGatherTimeoutMs: 500,
    onHostStartMatch: async () => ({ ok: true }),
    onHostGetSeatState: (seatIndex) => ({ visibleRackSeat: seatIndex, rack: [] })
  });
  const guest = new CwMultiplayerManager({
    rtcPeerConnectionFactory: rtcNet.factory(),
    broadcastChannelFactory: bus.factory(),
    iceGatherTimeoutMs: 500,
    onError: (e) => { guestError = e; }
  });

  const hosted = await host.hostDirectWebRtc({ displayName: 'HostOne' });
  const joined = await guest.joinDirectWebRtc({ inviteCode: hosted.inviteCode, displayName: 'GuestOne' });
  await host.acceptDirectReply(joined.replyCode);
  const synced = await waitFor(() => host.getLobbyView().seats.length === 2 && guest.getLobbyView().seats.length === 2);
  assert.equal(synced, true);
  await host.startMatch();
  const inMatch = await waitFor(() => guest.status === 'IN_MATCH');
  assert.equal(inMatch, true);

  // Host sends spoofed transport lifecycle frames over the host->guest DataChannel
  const hostEntry = Array.from(host.rtcPeers.values())[0];
  assert.ok(hostEntry?.dc, 'Expected host-side DataChannel for guest');
  hostEntry.dc.send(JSON.stringify({ type: 'room_created', room: 'SPOOF1', hostId: 'evil-host' }));
  hostEntry.dc.send(JSON.stringify({ type: 'peer_left', room: hosted.roomCode, peerId: host.peerId }));
  hostEntry.dc.send(JSON.stringify({ type: 'error', error: 'Spoofed transport error' }));
  await new Promise((r) => setTimeout(r, 40));

  assert.equal(guest.status, 'IN_MATCH', 'Guest must ignore spoofed lifecycle frames on DataChannel and stay IN_MATCH');
  assert.equal(guest.roomCode, hosted.roomCode, 'Guest roomCode must remain intact');
  assert.equal(guestError, null, 'Spoofed error envelope on DataChannel must not invoke guest onError');

  host.leaveRoom();
  guest.leaveRoom();

  // Stale joinDirectWebRtc rejection after switching to hostLocalTabRoom must NOT clobber the active Local Tab room
  const inviteHost = new CwMultiplayerManager({
    rtcPeerConnectionFactory: rtcNet.factory(),
    iceGatherTimeoutMs: 500
  });
  const validInvite = await inviteHost.hostDirectWebRtc({ displayName: 'InviteHost' });

  let rejectAnswer;
  const slowJoiner = new CwMultiplayerManager({
    broadcastChannelFactory: bus.factory(),
    rtcPeerConnectionFactory: () => ({
      iceGatheringState: 'complete',
      setRemoteDescription: async () => {},
      createAnswer: () => new Promise((_, reject) => { rejectAnswer = reject; }),
      setLocalDescription: async () => {},
      close() {}
    })
  });
  const pendingJoin = slowJoiner.joinDirectWebRtc({ inviteCode: validInvite.inviteCode, displayName: 'SlowJoiner' });
  await waitFor(() => typeof rejectAnswer === 'function');

  const localRoom = await slowJoiner.hostLocalTabRoom({ displayName: 'SwitchedLocalHost' });
  assert.equal(slowJoiner.transportMode, TRANSPORT_MODES.LOCAL_TAB);
  assert.equal(slowJoiner.status, 'LOBBY');

  rejectAnswer(new Error('Answer negotiation aborted'));
  await assert.rejects(() => pendingJoin, /Answer negotiation aborted/);
  assert.equal(slowJoiner.transportMode, TRANSPORT_MODES.LOCAL_TAB, 'Stale joinDirectWebRtc rejection must not clobber Local Tab transport');
  assert.equal(slowJoiner.status, 'LOBBY');
  assert.equal(slowJoiner.roomCode, localRoom.roomCode);

  slowJoiner.leaveRoom();
  inviteHost.leaveRoom();
});

test('Regression guard: browser multiplayer lists SHIFTY, excludes FFA_GROWING, and runs a SHIFTY Local Tab match', async () => {
  loadBundledEnglishLexicon();
  assert.equal(CwMultiplayerManager.MULTIPLAYER_MODES.includes('SHIFTY'), true, 'MULTIPLAYER_MODES must include SHIFTY');
  assert.equal(CwMultiplayerManager.MULTIPLAYER_MODES.includes('FFA_GROWING'), false, 'MULTIPLAYER_MODES must not mix Free-for-All and Growing Board');

  const bus = new FakeBroadcastBus();
  let hostState = null;
  let guestState = null;
  const host = new CwMultiplayerManager({
    broadcastChannelFactory: bus.factory(),
    onHostStartMatch: async (fullConfig) => {
      const res = callJson(wasm.startMode, JSON.stringify({ ...fullConfig, seed: 7742 }));
      return res;
    },
    onHostGetSeatState: (seatIndex) => {
      const res = callJson(wasm.getStateForSeat, seatIndex);
      return res.ok ? res.state : null;
    },
    onMatchStarted: ({ state }) => { hostState = state; }
  });
  const guest = new CwMultiplayerManager({
    broadcastChannelFactory: bus.factory(),
    onMatchStarted: ({ state }) => { guestState = state; }
  });

  const hosted = await host.hostLocalTabRoom({
    displayName: 'ShiftyHost',
    matchConfig: {
      gameMode: 'SHIFTY',
      language: 'en',
      boardSize: 9,
      shiftyIntervalTurns: 2,
      shiftyLineShiftsEnabled: true,
      shiftyRingRotationEnabled: false
    }
  });
  await guest.joinLocalTabRoom({ roomCode: hosted.roomCode, displayName: 'ShiftyGuest' });
  assert.equal(await waitFor(() => host.getLobbyView().seats.length === 2), true);

  await host.startMatch();
  assert.equal(await waitFor(() => hostState && guestState), true);
  assert.equal(hostState.board.width, 9);
  assert.equal(hostState.shiftyEnabled, true, 'Host SHIFTY multiplayer state must enable shiftyEnabled');
  assert.equal(guestState.board.width, 9);
  assert.equal(guestState.shiftyEnabled, true, 'Guest SHIFTY multiplayer state must enable shiftyEnabled');
  assert.equal(hostState.visibleRackSeat, 0);
  assert.equal(guestState.visibleRackSeat, 1);

  host.leaveRoom();
  guest.leaveRoom();
});

// A room over the Local Tab transport whose match state is just { seat, turn }.
async function startLocalRoom(guestNames) {
  const bus = new FakeBroadcastBus();
  const table = { turn: 0, actions: [] };
  const host = new CwMultiplayerManager({
    broadcastChannelFactory: bus.factory(),
    onHostStartMatch: async () => { table.turn = 0; return { ok: true }; },
    onHostGetSeatState: (seat) => ({ seat, turn: table.turn }),
    onHostSeatAction: async (seat, action) => {
      table.turn++;
      table.actions.push([seat, action.type]);
      return { ok: true };
    }
  });
  const { roomCode } = await host.hostLocalTabRoom({ displayName: 'Hanna' });
  const join = async (displayName, seatTokenStore) => {
    const seen = { started: [], states: [], errors: [], lobbies: 0 };
    const guest = new CwMultiplayerManager({
      broadcastChannelFactory: bus.factory(),
      seatTokenStore,
      onMatchStarted: (m) => seen.started.push(m),
      onStateSync: (state) => seen.states.push(state),
      onBackToLobby: () => { seen.lobbies++; },
      onError: (e) => seen.errors.push(e)
    });
    await guest.joinLocalTabRoom({ roomCode, displayName });
    assert.equal(await waitFor(() => guest.getEncryptionSummary().encrypted && host.peerKeys.has(guest.peerId)), true);
    return { guest, seen, store: seatTokenStore };
  };
  const guests = [];
  for (const name of guestNames) guests.push(await join(name, new Map()));
  return { host, table, join, guests, roomCode };
}

test('A guest whose connection drops takes their seat back, and a rematch leaves out players who are gone', async () => {
  const { host, table, join, guests, roomCode } = await startLocalRoom(['Gus', 'Ida']);
  const [gus, ida] = guests;
  await host.startMatch();
  assert.equal(await waitFor(() => gus.seen.started.length === 1 && ida.seen.started.length === 1), true);
  const token = gus.store.get(roomCode);
  assert.ok(token);
  assert.notEqual(token, ida.store.get(roomCode));
  assert.equal(JSON.stringify(ida.guest.lobbySnapshot).includes(token), false, 'Seat tokens must not reach other players');

  gus.guest.leaveRoom();
  assert.equal(await waitFor(() => host.humanPeers.some((p) => !p.connected)), true);

  // Someone without the token only waits in the lobby, and Ida keeps her seat while the roster changes.
  const stranger = await join('Gus', new Map());
  assert.equal(stranger.seen.started.length, 0);
  assert.equal(ida.guest.mySeatIndex, 2);
  stranger.guest.leaveRoom();

  const back = await join('Gus', gus.store);
  assert.equal(await waitFor(() => back.seen.started.length === 1), true, 'The returning guest must get the match');
  assert.equal(back.guest.mySeatIndex, 1);
  assert.deepEqual(back.seen.started[0].state, { seat: 1, turn: 0 });
  await back.guest.sendGuestAction({ type: 'PASS' });
  assert.equal(await waitFor(() => table.actions.length === 1), true);
  assert.deepEqual(table.actions[0], [1, 'PASS']);
  assert.equal(ida.guest.mySeatIndex, 2);

  // The relay can take a while to notice a dead socket: the token also takes over from it.
  const again = await join('Gus', gus.store);
  assert.equal(await waitFor(() => again.seen.started.length === 1 && back.guest.status === 'DISCONNECTED'), true);
  assert.equal(host.matchSeats[1].peerId, again.guest.peerId);

  ida.guest.leaveRoom();
  assert.equal(await waitFor(() => host.humanPeers.some((p) => !p.connected)), true);
  await host.startMatch();
  assert.deepEqual(host.matchSeats.map((s) => s.displayName), ['Hanna', 'Gus']);
  host.leaveRoom();
  again.guest.leaveRoom();
});

test('A kicked guest cannot use their seat token to come back', async () => {
  const { host, join, guests } = await startLocalRoom(['Gus']);
  await host.startMatch();
  assert.equal(await waitFor(() => guests[0].seen.started.length === 1), true);
  await host.kickPeer(guests[0].guest.peerId);
  assert.equal(await waitFor(() => guests[0].guest.status === 'DISCONNECTED'), true);
  const back = await join('Gus', guests[0].store);
  await new Promise((r) => setTimeout(r, 60));
  assert.equal(back.seen.started.length, 0);
  host.leaveRoom();
  back.guest.leaveRoom();
});

test('Encrypted rooms refuse plaintext and re-keying, and apply host updates in order', async () => {
  const { host, table, guests } = await startLocalRoom(['Gus']);
  const { guest, seen } = guests[0];
  await host.startMatch();
  assert.equal(await waitFor(() => seen.started.length === 1), true);
  const inject = (to, from, payload) => to.handleRawMessage({ type: 'relay', peerId: from, payload }, null);

  const before = seen.states.length;
  await inject(guest, host.peerId, { kind: 'state_sync', seatIndex: 0, state: { forged: true } });
  await inject(host, guest.peerId, { kind: 'seat_action', action: { type: 'RESIGN' } });
  assert.equal(seen.states.length, before);
  assert.equal(table.actions.length, 0);

  const attacker = new CwMultiplayerManager();
  await attacker.initCryptoKeys();
  const code = guest.safetyCode;
  await inject(guest, host.peerId, { kind: 'host_welcome', pubKeyJwk: attacker.publicKeyJwk });
  await inject(host, guest.peerId, { kind: 'hello', displayName: 'Eve', pubKeyJwk: attacker.publicKeyJwk });
  assert.equal(guest.safetyCode, code);
  assert.equal(host.safetyCode, code);
  assert.equal(host.humanPeers[1].displayName, 'Gus');

  // A large update takes longer to decrypt than the small one behind it.
  for (let i = 0; i < 40; i++) {
    seen.states.length = 0;
    const big = await host.encryptForPeer(guest.peerId, { kind: 'state_sync', state: { n: 1, pad: 'x'.repeat(60000) } });
    const small = await host.encryptForPeer(guest.peerId, { kind: 'state_sync', state: { n: 2 } });
    await Promise.all([inject(guest, host.peerId, big), inject(guest, host.peerId, small)]);
    assert.deepEqual(seen.states.map((s) => s.n), [1, 2]);
  }
  host.leaveRoom();
  guest.leaveRoom();
});

test('After a match everyone goes back to the lobby together and plays another mode without rejoining', async () => {
  const { host, join, guests } = await startLocalRoom(['Gus', 'Ida']);
  const [gus, ida] = guests;
  await gus.guest.toggleReady();
  await host.startMatch();
  assert.equal(await waitFor(() => gus.seen.started.length === 1 && ida.seen.started.length === 1), true);
  const peerIds = [gus.guest.peerId, ida.guest.peerId];

  await host.returnToLobby();
  assert.equal(host.status, 'LOBBY');
  assert.equal(await waitFor(() => gus.seen.lobbies === 1 && ida.seen.lobbies === 1), true);
  for (const { guest } of guests) assert.equal(guest.status, 'LOBBY');
  assert.equal(gus.guest.guestReady, false);
  assert.equal(await waitFor(() => gus.guest.getLobbyView().seats.length === 3), true, 'Guests see who is still there');
  assert.equal(host.getLobbyView().seats.find((s) => s.displayName === 'Gus').ready, false);

  // One player goes, a new one comes, and the host picks another mode.
  ida.guest.leaveRoom();
  assert.equal(await waitFor(() => host.humanPeers.length === 2), true);
  const zoe = await join('Zoe', new Map());
  await host.updateMatchConfig({ gameMode: 'FREE_FOR_ALL' });
  assert.equal(await waitFor(() => gus.guest.getLobbyView().matchConfig.gameMode === 'FREE_FOR_ALL'), true);
  await host.startMatch();
  assert.equal(await waitFor(() => gus.seen.started.length === 2 && zoe.seen.started.length === 1), true);
  assert.deepEqual(host.matchSeats.map((s) => s.displayName), ['Hanna', 'Gus', 'Zoe']);
  assert.equal(gus.seen.started[1].matchConfig.gameMode, 'FREE_FOR_ALL');
  assert.equal(gus.guest.peerId, peerIds[0], 'Gus never reconnected');
  assert.deepEqual([...gus.seen.errors, ...zoe.seen.errors], []);

  host.leaveRoom();
  gus.guest.leaveRoom();
  zoe.guest.leaveRoom();
});

test('Only the host can take a room back to the lobby, and it closes when the host leaves', async () => {
  const { host, guests } = await startLocalRoom(['Gus', 'Ida']);
  const [gus, ida] = guests;
  await host.startMatch();
  assert.equal(await waitFor(() => gus.seen.started.length === 1 && ida.seen.started.length === 1), true);
  await gus.guest.returnToLobby();
  assert.equal(gus.guest.status, 'IN_MATCH');
  await ida.guest.handleGuestMessage(gus.guest.peerId, { kind: 'back_to_lobby' });
  assert.equal(ida.guest.status, 'IN_MATCH', 'Another guest cannot send it');

  await host.returnToLobby();
  assert.equal(await waitFor(() => gus.guest.status === 'LOBBY' && ida.guest.status === 'LOBBY'), true);
  host.leaveRoom();
  assert.equal(await waitFor(() => gus.guest.status === 'DISCONNECTED' && ida.guest.status === 'DISCONNECTED'), true);
  assert.match(gus.seen.errors.at(-1), /host left/i);
});

test('A quiet player keeps sending the relay a sign of life until they leave', async () => {
  const sent = [];
  const socket = { readyState: 1, send: (raw) => sent.push(JSON.parse(raw)), close() {} };
  const host = new CwMultiplayerManager({ webSocketFactory: () => socket, relayKeepaliveMs: 10 });
  const hosting = host.hostRoom({ displayName: 'Hanna' });
  assert.equal(await waitFor(() => typeof socket.onopen === 'function'), true);
  socket.onopen();
  socket.onmessage({ data: JSON.stringify({ type: 'room_created', room: 'K7M9PQ', hostId: host.peerId }) });
  await hosting;
  const keepalives = () => sent.filter((m) => m.target === 'cw-keepalive').length;
  assert.equal(await waitFor(() => keepalives() >= 2), true);
  host.leaveRoom();
  const count = keepalives();
  await new Promise((r) => setTimeout(r, 50));
  assert.equal(keepalives(), count);
});

// The relay as a room sees it (signaling-server/server.go), with sockets a test can cut.
class FakeRelay {
  constructor() {
    this.rooms = new Map(); // code -> { hostId, hostToken, peers: Map<peerId, socket> }
    this.sockets = new Set();
    this.isDown = false;
    this.codes = 0;
  }
  factory() {
    return () => {
      const socket = { readyState: 0, code: null, peerId: null, isMute: false };
      socket.close = () => this.drop(socket, false);
      socket.send = (raw) => { if (socket.readyState === 1 && !socket.isMute) queueMicrotask(() => this.receive(socket, JSON.parse(raw))); };
      queueMicrotask(() => {
        if (this.isDown) {
          this.drop(socket, true);
          return;
        }
        socket.readyState = 1;
        this.sockets.add(socket);
        socket.onopen?.();
      });
      return socket;
    };
  }
  deliver(socket, env) {
    queueMicrotask(() => { if (socket.readyState === 1 && !socket.isMute) socket.onmessage?.({ data: JSON.stringify(env) }); });
  }
  receive(socket, env) {
    if (socket.readyState !== 1) return;
    if (env.type === 'create_room') {
      const keeps = env.room && env.hostToken && !this.rooms.has(env.room);
      const code = keeps ? env.room : `ROOM${10 + this.codes++}`;
      const hostToken = keeps ? env.hostToken : `token-${code}`;
      this.rooms.set(code, { hostId: env.peerId, hostToken, peers: new Map([[env.peerId, socket]]) });
      Object.assign(socket, { code, peerId: env.peerId });
      this.deliver(socket, { type: 'room_created', room: code, hostId: env.peerId, hostToken });
    } else if (env.type === 'join_room') {
      const room = this.rooms.get(env.room);
      if (!room) return this.deliver(socket, { type: 'error', error: 'room not found' });
      const current = room.peers.get(env.peerId);
      const provesHost = env.peerId === room.hostId && env.hostToken === room.hostToken;
      if (current && current !== socket) {
        if (!provesHost) return this.deliver(socket, { type: 'error', error: 'peerId already active in room' });
        this.deliver(current, { type: 'error', error: 'host connected from another page' });
        this.leave(current);
      } else if (!current && env.peerId === room.hostId && !provesHost) {
        return this.deliver(socket, { type: 'error', error: 'host reclaim requires valid hostToken' });
      }
      if (current !== socket) for (const other of room.peers.values()) this.deliver(other, { type: 'peer_joined', peerId: env.peerId });
      room.peers.set(env.peerId, socket);
      this.rooms.set(env.room, room);
      Object.assign(socket, { code: env.room, peerId: env.peerId });
      this.deliver(socket, { type: 'room_joined', room: env.room, peerId: env.peerId, hostId: room.hostId, peers: [...room.peers.keys()] });
    } else if (env.type === 'relay') {
      const target = this.rooms.get(socket.code)?.peers.get(env.target);
      if (target) this.deliver(target, { ...env, peerId: socket.peerId });
    }
    return undefined;
  }
  leave(socket) {
    const room = this.rooms.get(socket.code);
    if (room?.peers.get(socket.peerId) !== socket) return;
    room.peers.delete(socket.peerId);
    for (const other of room.peers.values()) this.deliver(other, { type: 'peer_left', peerId: socket.peerId });
    if (room.peers.size === 0) this.rooms.delete(socket.code);
  }
  /** Ends a connection. [tellPlayer] is what a real socket does when the network, not the page, ends it. */
  drop(socket, tellPlayer = true) {
    if (socket.readyState === 3) return;
    socket.readyState = 3;
    this.sockets.delete(socket);
    this.leave(socket);
    if (tellPlayer) queueMicrotask(() => socket.onclose?.());
  }
  restart() {
    this.rooms.clear();
    for (const socket of [...this.sockets]) this.drop(socket);
  }
}

async function startRelayRoom() {
  const relay = new FakeRelay();
  const quick = { webSocketFactory: relay.factory(), reconnectDelaysMs: [0, 10], rejoinTimeoutMs: 200, hostAwayLobbyMs: 300 };
  const table = { turn: 0 };
  const hostOptions = {
    ...quick,
    onHostStartMatch: async () => ({ ok: true }),
    onHostGetSeatState: (seat) => ({ seat, turn: table.turn }),
    onHostSeatAction: async () => { table.turn++; return { ok: true }; }
  };
  const host = new CwMultiplayerManager(hostOptions);
  const { roomCode } = await host.hostRoom({ displayName: 'Hanna' });
  const seen = { started: [], states: [], errors: [], lobbies: 0 };
  const guest = new CwMultiplayerManager({
    ...quick,
    onMatchStarted: (m) => seen.started.push(m),
    onStateSync: (state) => seen.states.push(state),
    onBackToLobby: () => { seen.lobbies++; },
    onError: (e) => seen.errors.push(e)
  });
  await guest.joinRoom({ roomCode, displayName: 'Gus' });
  const isEncrypted = (h = host) => guest.peerKeys.has(guest.hostPeerId) && h.peerKeys.has(guest.peerId) && guest.safetyCode === h.safetyCode;
  assert.equal(await waitFor(() => isEncrypted()), true);
  /** Both can play on: the guest's next move reaches the host, and the result comes back encrypted. */
  const assertPlaysOn = async (h = host) => {
    assert.equal(await waitFor(() => !guest.isWaitingForConnection() && !h.isWaitingForConnection() && isEncrypted(h)), true);
    const turn = table.turn;
    assert.deepEqual(await guest.sendGuestAction({ type: 'PASS' }), { ok: true });
    assert.equal(await waitFor(() => seen.states.at(-1)?.turn === turn + 1), true, 'The move comes back');
    assert.equal(guest.status, 'IN_MATCH');
  };
  return { relay, host, hostOptions, guest, seen, table, roomCode, assertPlaysOn };
}

test('A dropped connection comes back by itself, for the guest, the host and both after a relay restart', async () => {
  const { relay, host, guest, seen, table, roomCode, assertPlaysOn } = await startRelayRoom();
  await host.startMatch();
  assert.equal(await waitFor(() => seen.started.length === 1), true);
  await assertPlaysOn();

  // The guest's connection drops, and the first tries fail too.
  relay.isDown = true;
  relay.drop(guest.ws);
  assert.equal(await waitFor(() => guest.reconnecting && guest.reconnectTries > 2), true);
  assert.equal(guest.status, 'IN_MATCH', 'The match stays on screen');
  assert.equal((await guest.sendGuestAction({ type: 'PASS' })).ok, false, 'A move is refused, not lost');
  relay.isDown = false;
  await assertPlaysOn();
  assert.equal(guest.mySeatIndex, 1);

  // The host's connection drops. The guest waits for them.
  relay.isDown = true;
  relay.drop(host.ws);
  assert.equal(await waitFor(() => guest.hostAway), true);
  assert.equal(guest.status, 'IN_MATCH');
  table.turn++; // The host can play on alone, and the guest hears about it afterwards
  relay.isDown = false;
  assert.equal(await waitFor(() => seen.states.at(-1)?.turn === table.turn), true);
  await assertPlaysOn();
  assert.equal(host.roomCode, roomCode);

  // The relay restarts and forgets every room.
  relay.restart();
  await new Promise((r) => setTimeout(r, 0)); // Both pages hear that their connection closed
  await assertPlaysOn();
  assert.equal(host.roomCode, roomCode);
  assert.equal(guest.roomCode, roomCode);

  // A connection that died without a word is found out when the page is looked at again.
  const [deadSocket, goodSocket] = [guest.ws, host.ws];
  deadSocket.isMute = true;
  host.checkConnection();
  guest.checkConnection();
  assert.equal(await waitFor(() => guest.ws && guest.ws !== deadSocket), true);
  await assertPlaysOn();
  assert.equal(host.ws, goodSocket, 'A healthy connection stays');
  assert.deepEqual(seen.errors, []);
  assert.equal(seen.lobbies, 0);
  host.leaveRoom();
  guest.leaveRoom();
});

test('A host who reloads the page gets the room and its match back, and the old page stops', async () => {
  const { host, hostOptions, guest, seen, roomCode, assertPlaysOn } = await startRelayRoom();
  await host.startMatch();
  assert.equal(await waitFor(() => seen.started.length === 1), true);
  const saved = JSON.parse(JSON.stringify(host.getHostSnapshot()));
  assert.equal(guest.getHostSnapshot(), null);

  // The new page opens before the relay has noticed that the old one is gone.
  const errors = [];
  host.callbacks.onError = (e) => errors.push(e);
  const reloaded = new CwMultiplayerManager(hostOptions);
  await reloaded.resumeHosting(saved, true);
  await assertPlaysOn(reloaded);
  assert.equal(reloaded.roomCode, roomCode);
  assert.equal(await waitFor(() => host.status === 'DISCONNECTED'), true);
  assert.match(errors.join(), /another page/);
  await new Promise((r) => setTimeout(r, 60));
  assert.equal(host.status, 'DISCONNECTED', 'The two pages do not fight over the room');

  // Back again, but without the match: everyone meets in the lobby.
  const again = new CwMultiplayerManager(hostOptions);
  await again.resumeHosting(JSON.parse(JSON.stringify(reloaded.getHostSnapshot())), false);
  assert.equal(await waitFor(() => guest.status === 'LOBBY' && seen.lobbies === 1), true);
  assert.equal(await waitFor(() => again.getLobbyView().seats.length === 2), true);
  again.leaveRoom();
  assert.equal(await waitFor(() => guest.status === 'DISCONNECTED'), true, 'Leaving on purpose closes the room at once');
  assert.match(seen.errors.at(-1), /host left/i);
});

test('A lobby closes when its host stays away, and a missed match ends in the lobby', async () => {
  const { relay, host, guest, seen } = await startRelayRoom();
  await guest.toggleReady();
  await host.startMatch();
  assert.equal(await waitFor(() => seen.started.length === 1), true);
  // The host goes back to the lobby while the guest is away.
  relay.isDown = true;
  relay.drop(guest.ws);
  assert.equal(await waitFor(() => host.humanPeers.some((p) => !p.connected)), true);
  await host.returnToLobby();
  relay.isDown = false;
  assert.equal(await waitFor(() => guest.status === 'LOBBY' && !guest.reconnecting && host.getLobbyView().seats.length === 2), true);
  assert.equal(seen.lobbies, 1);

  relay.isDown = true;
  relay.drop(host.ws);
  assert.equal(await waitFor(() => guest.hostAway), true);
  assert.equal(guest.status, 'LOBBY', 'It waits a while first');
  assert.equal(await waitFor(() => guest.status === 'DISCONNECTED'), true);
  assert.match(seen.errors.at(-1), /host left/i);
  host.leaveRoom();
});

test('A guest who is ready for the next match still is after their connection comes back', async () => {
  const { relay, host, guest, seen } = await startRelayRoom();
  await host.startMatch();
  assert.equal(await waitFor(() => seen.started.length === 1), true);
  await host.returnToLobby();
  assert.equal(await waitFor(() => guest.status === 'LOBBY'), true);
  await guest.toggleReady();
  const guestSeat = () => host.getLobbyView().seats.find((s) => !s.isHost);
  assert.equal(await waitFor(() => guestSeat()?.ready === true), true);

  relay.isDown = true;
  relay.drop(guest.ws);
  assert.equal(await waitFor(() => !guestSeat()), true);
  relay.isDown = false;
  assert.equal(await waitFor(() => guestSeat() && !guest.reconnecting), true);
  assert.equal(await waitFor(() => guestSeat().ready === true), true, 'The host sees what the guest sees');
  assert.equal(guest.guestReady, true);
  host.leaveRoom();
  guest.leaveRoom();
});
