(() => {
  'use strict';

  let wasm = null;
  let catalog = null;
  let manifestPacks = new Map();
  const loadedLanguages = new Set();
  const languageLoadEpoch = new Map();
  // Languages whose loaded dictionary is a player's custom word list, which belongs to one match only.
  const customDictLanguages = new Set();
  let activeCustomDictFile = null;

  let matchState = null;
  // True while matchState came from a multiplayer host. This browser's own engine holds no copy of that
  // match (it may hold an older solo game), so it can't be played or saved here without the host.
  let matchIsHosted = false;
  // True while matchState is a match of the multiplayer room this browser is in, as host or guest.
  let matchIsFromRoom = false;
  let roomWaitShown = '';
  let draftPlacements = []; // [{ x, y, tileId, blank }]
  let blankExchanges = []; // Blanks taken off the board this turn: [{ x, y, tileId, blankId }], tileId goes in their place
  let peelSelectedCoords = []; // [{ x, y }] for DAILY_BOARD_CLEAR
  let selectedRackTileId = null;
  let cursor = null; // { x, y, dir: 'H' | 'V' }
  let swapMode = false;
  let giftMode = false;
  let swapSelectedIds = new Set();
  let sortModeIndex = 0;
  let aiBusy = false;
  let pendingBlankPlacement = null;
  let tickerHandle = null;
  let tickerIntervalMs = 0;
  let reactionTimeout = null;

  // Rack Practice transient UI state
  let practiceDraftText = '';
  let hookSelectedLetters = new Set();

  // Mode Hub UI state (populated from catalog.modeCategories & catalog.modes)
  let hubCategory = 'standard';
  let hubSelectedMode = 'STANDARD';
  let setupFocusMode = null; // null = full hub; string = focused mode setup launched from Home card
  let cfgShiftyInterval = 3;
  let cfgShiftyRingCenterOnly = false;
  let cfgSeatKinds = ['HUMAN', 'AI', 'AI', 'AI'];

  let lastMatchConfig = {
    gameMode: 'STANDARD',
    mode: 'SOLO_AI',
    playerCount: 2,
    preset: 'STANDARD',
    language: 'en',
    aiLevel: 5,
    aiStyle: 'BALANCED',
    playerName: 'You',
    boardSize: 11,
    coopTarget: 350,
    hardModeDecay: false,
    decayStyle: 'NONE',
    showAllRacks: false,
    themeCategory: 'FOODS',
    themeRackSize: 10,
    customThemeWords: '',
    gridSize: 'MEDIUM',
    subMode: 'RACK'
  };

  let lastShiftySetup = {
    boardSize: 11,
    intervalTurns: 3,
    lineShiftsEnabled: true,
    ringRotationEnabled: false,
    ringCenterOnly: false
  };

  let activeMatchConfig = null;
  let setupRequestGeneration = 0;
  let pendingCustomDictFile = null;

  let mp = null;
  let lastPreviewValid = false;
  let lastPreviewScore = 0;
  let gridlockSelectedCoord = null;
  let gridlockHighlightedWordKey = null;

  // Android-matched Screen & Home Tab state
  let activeScreen = 'home'; // 'home' | 'match'
  let activeHomeTab = 'play'; // 'play' | 'daily' | 'you'
  let lastRecordedFinishKey = null;

  const AI_BANDS = [
    { id: 'EASY', label: 'Easy', level: 2, min: 1, max: 3 },
    { id: 'MEDIUM', label: 'Medium', level: 5, min: 4, max: 6 },
    { id: 'HARD', label: 'Hard', level: 8, min: 7, max: 9 },
    { id: 'EXPERT', label: 'Expert', level: 11, min: 10, max: 12 }
  ];

  let browserStats = {
    games: 0,
    wins: 0,
    elo: 1200,
    totalScore: 0,
    bestWord: '',
    bestWordScore: 0,
    beatenLadderLevels: [],
    recentGames: []
  };

  const STORAGE_CUSTOM_RULESETS = 'cw-custom-rulesets';
  const STORAGE_PINNED_RULESETS = 'cw-pinned-rulesets';
  const STORAGE_ACTIVE_MATCH = 'cw-active-match';
  const STORAGE_ROOM_SEAT = 'cw-room-seat';
  const STORAGE_HOSTED_ROOM = 'cw-hosted-room';
  const STORAGE_ROOM_TAB = 'cw-room-tab';
  const HOSTED_ROOM_MAX_AGE_MS = 60 * 60 * 1000; // As long as the relay keeps a quiet room
  const STORAGE_DAILY_PROGRESS = 'cw-daily-progress';
  const STORAGE_FIRST_LESSON = 'cw-first-lesson';
  let customRulesets = [];
  let pinnedRulesetIds = new Set();
  let activeMatchJournal = null;
  // The same record for a match that this browser hosts in a room. It is kept with the room, not as the saved game.
  let hostedMatchJournal = null;
  let savedActiveMatch = null;
  let savedMatchError = '';
  let dailyProgressByDate = {};
  let showAllRulesets = false;
  let homeInDevExpanded = false;
  let showMpInDevModes = false;

  const DEFAULT_DISPLAY_PREFS = {
    highContrast: false,
    boardTheme: 'CLASSIC_IVORY',
    tileTheme: 'CLASSIC_IVORY',
    colorVision: 'STANDARD',
    readingFont: 'DEFAULT',
    fontScale: 1,
    showCoords: false,
    bonusPatterns: false,
    reduceMotion: false
  };
  let displayPrefs = { ...DEFAULT_DISPLAY_PREFS };

  const el = (id) => document.getElementById(id);

  function aiBandForLevel(level) {
    const lv = Number(level) || 5;
    return AI_BANDS.find((b) => lv >= b.min && lv <= b.max) || AI_BANDS[1];
  }

  function loadBrowserStats() {
    try {
      const raw = localStorage.getItem('cw-browser-stats');
      if (!raw) return;
      const parsed = JSON.parse(raw);
      if (parsed && typeof parsed === 'object') {
        browserStats = {
          games: Number(parsed.games) || 0,
          wins: Number(parsed.wins) || 0,
          elo: Number.isFinite(Number(parsed.elo)) && Number(parsed.elo) > 0 ? Math.round(Number(parsed.elo)) : 1200,
          totalScore: Number(parsed.totalScore) || 0,
          bestWord: String(parsed.bestWord || ''),
          bestWordScore: Number(parsed.bestWordScore) || 0,
          beatenLadderLevels: Array.isArray(parsed.beatenLadderLevels) ? parsed.beatenLadderLevels.map(Number) : [],
          recentGames: Array.isArray(parsed.recentGames) ? parsed.recentGames.slice(0, 10) : []
        };
      }
    } catch {}
  }

  function saveBrowserStats() {
    try {
      localStorage.setItem('cw-browser-stats', JSON.stringify(browserStats));
    } catch {}
  }

  function loadCustomRulesets() {
    try {
      const raw = localStorage.getItem(STORAGE_CUSTOM_RULESETS);
      if (!raw) return;
      const parsed = JSON.parse(raw);
      if (Array.isArray(parsed)) {
        customRulesets = parsed
          .filter((r) => r && typeof r === 'object' && typeof r.id === 'string' && r.id.trim())
          .map((r) => ({ ...r, isCustom: true }));
      }
    } catch {}
  }

  function saveCustomRulesets() {
    try {
      localStorage.setItem(STORAGE_CUSTOM_RULESETS, JSON.stringify(customRulesets));
    } catch {}
  }

  function loadPinnedRulesets() {
    try {
      const raw = localStorage.getItem(STORAGE_PINNED_RULESETS);
      if (!raw) return;
      const parsed = JSON.parse(raw);
      if (Array.isArray(parsed)) {
        pinnedRulesetIds = new Set(parsed.map(String));
      }
    } catch {}
  }

  function savePinnedRulesets() {
    try {
      localStorage.setItem(STORAGE_PINNED_RULESETS, JSON.stringify(Array.from(pinnedRulesetIds)));
    } catch {}
  }

  function isPersistableMode(modeId) {
    const id = normalizeModeId(modeId);
    return !['RACK_PRACTICE', 'FREE_FOR_ALL', 'FFA_GROWING', 'SPEED_BLITZ'].includes(id);
  }

  function loadSavedActiveMatch() {
    savedActiveMatch = null;
    try {
      const raw = localStorage.getItem(STORAGE_ACTIVE_MATCH);
      if (!raw) return;
      const parsed = JSON.parse(raw);
      if (parsed && parsed.version === 1 && parsed.config && typeof parsed.config === 'object' && Array.isArray(parsed.actions)) {
        savedActiveMatch = parsed;
      }
    } catch {
      savedActiveMatch = null;
    }
  }

  function saveActiveMatchJournal() {
    if (!activeMatchJournal || !activeMatchJournal.config) return;
    try {
      const serialized = JSON.stringify(activeMatchJournal);
      localStorage.setItem(STORAGE_ACTIVE_MATCH, serialized);
      savedActiveMatch = activeMatchJournal;
    } catch {}
  }

  // Records one replayable step of the current match. AI choices travel with the step that made them.
  function journalStep(step, res) {
    const journal = activeMatchJournal || hostedMatchJournal;
    if (!journal) return;
    // Only the last of several sorts in a row matters.
    const last = journal.actions[journal.actions.length - 1];
    if (step.kind === 'RACK_ORDER' && last?.kind === 'RACK_ORDER' && last.seatIndex === step.seatIndex) journal.actions.pop();
    const decisions = Array.isArray(res?.decisions) ? res.decisions : [];
    journal.actions.push(decisions.length ? { ...step, decisions } : step);
  }

  let unsavedTickMs = 0;

  function journalTick(deltaMs, res) {
    const journal = activeMatchJournal || hostedMatchJournal;
    if (!journal) return;
    const actions = journal.actions;
    const last = actions[actions.length - 1];
    if (last?.kind === 'TICK' && last.deltaMs === deltaMs) {
      last.count += 1;
      if (Array.isArray(res?.decisions)) last.decisions = [...(last.decisions || []), ...res.decisions];
    } else {
      journalStep({ kind: 'TICK', deltaMs, count: 1 }, res);
    }
    // Clocks tick up to four times a second; storing every few seconds (and on leaving the page) is enough.
    unsavedTickMs += deltaMs;
    if (unsavedTickMs >= 5000 || res?.state?.status === 'FINISHED') {
      if (activeMatchJournal) {
        updateActiveMatchJournalSummary(res.state);
      } else {
        unsavedTickMs = 0;
        saveHostedRoom();
      }
    }
  }

  // ---- Coming back to a room after a reload ----
  // This tab remembers which room it is in. The host's browser also keeps the room and its match, because
  // nobody else has them.

  function readJson(storage, key) {
    try {
      return JSON.parse(storage.getItem(key) || 'null');
    } catch {
      return null;
    }
  }

  function saveHostedRoom() {
    const room = mp?.getHostSnapshot?.();
    if (!room) return;
    try {
      localStorage.setItem(STORAGE_HOSTED_ROOM, JSON.stringify({ savedAt: Date.now(), room, journal: hostedMatchJournal }));
    } catch {}
  }

  function loadHostedRoom() {
    const saved = readJson(localStorage, STORAGE_HOSTED_ROOM);
    const isUsable = saved?.room?.roomCode && saved.room.hostToken && Array.isArray(saved.room.humanPeers) &&
      Date.now() - Number(saved.savedAt) < HOSTED_ROOM_MAX_AGE_MS;
    return isUsable ? saved : null;
  }

  function rememberRoomInTab() {
    if (!mp?.isActive() || mp.transportMode !== 'RELAY') return;
    try {
      window.sessionStorage.setItem(STORAGE_ROOM_TAB, JSON.stringify({
        role: mp.role, roomCode: mp.roomCode, displayName: mp.displayName, relayUrl: mp.relayUrl
      }));
    } catch {}
    saveHostedRoom();
  }

  /** This tab is done with its room. [alsoHosted] is false while another page of this browser has the room open. */
  function forgetRoom(alsoHosted) {
    hostedMatchJournal = null;
    try {
      window.sessionStorage.removeItem(STORAGE_ROOM_TAB);
    } catch {}
    if (!alsoHosted) return;
    try {
      localStorage.removeItem(STORAGE_HOSTED_ROOM);
    } catch {}
  }

  /** After a reload, puts this tab back into the room it was in. */
  async function returnToRoomAfterReload() {
    let tab = null;
    try {
      tab = readJson(window.sessionStorage, STORAGE_ROOM_TAB);
    } catch {}
    if (!tab?.roomCode || !mp) return false;
    if (tab.role === 'HOST') {
      const saved = loadHostedRoom();
      if (saved?.room.roomCode !== tab.roomCode) return false;
      await reopenHostedRoom(saved);
      return true;
    }
    try {
      await mp.joinRoom({ roomCode: tab.roomCode, displayName: tab.displayName, relayUrl: tab.relayUrl });
      if (mp.status === 'LOBBY') openRoomLobby();
      return true;
    } catch {
      return false;
    }
  }

  function showBoardLoading(message) {
    el('board-loading')?.classList.remove('hidden');
    el('board-grid')?.classList.add('hidden');
    el('gridlock-stage')?.classList.add('hidden');
    el('practice-stage')?.classList.add('hidden');
    el('board-frame')?.classList.remove('hidden');
    setLoadingMessage(message);
  }

  /** Starts [saved] again in the engine and plays every recorded step. Returns the state it leads to. */
  async function replaySavedMatch(saved) {
    const cfg = savedMatchConfig(saved);
    forgetCustomDictionaries();
    const lang = cfg.language || 'en';
    if (normalizeModeId(cfg.gameMode) !== 'THEME_MODE') {
      await ensureLanguageLoaded(lang);
      if (normalizeModeId(cfg.gameMode) === 'STANDARD' && cfg.preset === 'BILINGUAL_EN_ES' && (lang === 'en' || lang === 'es')) {
        await ensureLanguageLoaded(lang === 'en' ? 'es' : 'en');
      }
      if (cfg.customRuleset) {
        try {
          const parsedCustom = typeof cfg.customRuleset === 'string' ? JSON.parse(cfg.customRuleset) : cfg.customRuleset;
          const extraLangs = Array.isArray(parsedCustom?.languageCodes) ? parsedCustom.languageCodes : [];
          for (const extra of extraLangs) {
            if (extra && extra !== lang) await ensureLanguageLoaded(extra);
          }
        } catch {}
      }
    }

    const startRes = callJson(wasm.startMode, JSON.stringify(cfg));
    if (!startRes.ok) {
      throw new Error(startRes.error || 'Could not restore saved game');
    }
    let restoredState = startRes.state;
    for (const step of (saved.actions || [])) {
      const stepRes = callJson(wasm.replayStep, JSON.stringify(step));
      if (!stepRes.ok) {
        throw new Error(stepRes.error || 'Saved game step could not be replayed');
      }
    }
    const finalStateRes = callJson(wasm.getState);
    if (finalStateRes.ok && finalStateRes.state) {
      restoredState = finalStateRes.state;
    }
    return restoredState;
  }

  /** Brings back a room this browser hosted, with its match when that can be replayed. */
  async function reopenHostedRoom(saved) {
    let state = null;
    if (saved.room.status === 'IN_MATCH' && saved.journal?.config) {
      setActiveScreen('match');
      showBoardLoading('Reopening your room…');
      try {
        state = await replaySavedMatch(saved.journal);
      } catch {}
      el('board-loading')?.classList.add('hidden');
    }
    activeMatchJournal = null;
    hostedMatchJournal = state ? { ...saved.journal, actions: [...saved.journal.actions] } : null;
    matchIsHosted = false;
    if (state) {
      matchState = state;
      matchIsFromRoom = true;
      activeCustomDictFile = null;
      activeMatchConfig = { ...(saved.journal.activeMatchConfig || saved.journal.config) };
      // Its result, if it has one, was counted before the reload.
      lastRecordedFinishKey = state.status === 'FINISHED' ? finishKey(state) : null;
      clearTransientTurnUi();
    }
    await mp.resumeHosting(saved.room, Boolean(state));
    if (state) {
      const hostState = callJson(wasm.getStateForSeat, 0);
      if (hostState.ok) matchState = hostState.state;
      renderAll();
      maybeRunAiTurn();
      ensureTickerRunning();
    } else {
      setActiveScreen('home');
      openRoomLobby();
      if (saved.room.status === 'IN_MATCH') {
        appendChatMessage({ sender: 'Room', text: 'The room is back, but its game could not be restored. Start a new one when everyone is here.' });
      }
    }
  }

  // The saved game is offered on Home unless a different match is still being played.
  function shouldOfferSavedMatch() {
    if (!savedActiveMatch?.summary) return false;
    if (!matchState || hasLostHostedMatch()) return true;
    return !activeMatchJournal && (matchState.status === 'FINISHED' || matchState.modeFamily === 'RACK_PRACTICE');
  }

  function clearSavedActiveMatch() {
    activeMatchJournal = null;
    savedActiveMatch = null;
    try {
      localStorage.removeItem(STORAGE_ACTIVE_MATCH);
    } catch {}
  }

  // True once a game holds something worth keeping: a move, not only a running clock.
  function journalHasProgress(journal) {
    return Boolean(journal?.actions?.some((step) => step.kind !== 'TICK' && step.kind !== 'RACK_ORDER')) || Number(journal?.summary?.turnNumber) > 1;
  }

  // Asks before a new or resumed game takes the player out of their room, which also ends it for the
  // guests when they are the host. True means go ahead.
  function confirmLeavingRoom() {
    if (!mp?.isActive()) return true;
    return window.confirm(translate(mp.isHost()
      ? 'This closes your room and ends the game for everyone in it. Continue?'
      : 'This takes you out of the room you are in. Continue?'));
  }

  // Asks before starting [gameMode] throws away an unfinished game. The browser keeps one saved game, so a
  // game that can be saved replaces it; a game that can't be saved is gone once another one starts.
  function confirmReplacingGame(gameMode, customDictFile) {
    const willBeSaved = isPersistableMode(gameMode) && !customDictFile;
    const replaced = activeMatchJournal || savedActiveMatch;
    if (willBeSaved && journalHasProgress(replaced)) {
      return window.confirm(translate(
        `Starting a new game replaces your unfinished game (${replaced.summary?.title || 'Saved Match'}, turn ${replaced.summary?.turnNumber || 1}). Continue?`
      ));
    }
    const losesUnsavedGame = !activeMatchJournal && !mp?.isActive() && !hasLostHostedMatch() &&
      matchState?.status === 'IN_PROGRESS' && matchState.modeFamily !== 'RACK_PRACTICE' &&
      (matchState.seats || []).some((seat) => Number(seat.score) !== 0);
    if (losesUnsavedGame) {
      return window.confirm(translate('This game can’t be saved, so starting another one ends it. Continue?'));
    }
    return true;
  }

  function buildSavedSummary(state) {
    return {
      title: state?.rulesetName || 'Saved Match',
      turnNumber: Number(state?.turnNumber) || 1,
      status: state?.status || 'IN_PROGRESS',
      scoresText: (state?.seats || []).map((s) => `${s.displayName}: ${s.score}`).join(' • ')
    };
  }

  function updateActiveMatchJournalSummary(state) {
    if (!activeMatchJournal || !state) return;
    if (state.status === 'FINISHED') {
      clearSavedActiveMatch();
      return;
    }
    unsavedTickMs = 0;
    activeMatchJournal.savedAt = Date.now();
    activeMatchJournal.summary = buildSavedSummary(state);
    saveActiveMatchJournal();
  }

  function loadDailyProgress() {
    dailyProgressByDate = {};
    try {
      const raw = localStorage.getItem(STORAGE_DAILY_PROGRESS);
      if (!raw) return;
      const parsed = JSON.parse(raw);
      if (parsed && typeof parsed === 'object') {
        dailyProgressByDate = parsed;
      }
    } catch {
      dailyProgressByDate = {};
    }
  }

  function saveDailyProgress() {
    try {
      const dates = Object.keys(dailyProgressByDate).sort();
      while (dates.length > 14) {
        delete dailyProgressByDate[dates.shift()];
      }
      localStorage.setItem(STORAGE_DAILY_PROGRESS, JSON.stringify(dailyProgressByDate));
    } catch {}
  }

  // Read from the clock each time: the page can stay open past midnight, when the next daily games start.
  function localTodayIso() {
    const d = new Date();
    const y = d.getFullYear();
    const m = String(d.getMonth() + 1).padStart(2, '0');
    const day = String(d.getDate()).padStart(2, '0');
    return `${y}-${m}-${day}`;
  }

  function dailyIsoDateOf(state) {
    return state?.dailyIsoDate || state?.dailyPuzzle?.isoDate || state?.boardClear?.isoDate ||
      state?.bridge?.isoDate || state?.gridlock?.isoDate || null;
  }

  // Saves made before the date was stored still show it in their title.
  function savedMatchConfig(saved) {
    const cfg = saved.config;
    if (cfg.isoDate || !/^(DAILY_|GRIDLOCK)/.test(normalizeModeId(cfg.gameMode))) return cfg;
    const isoDate = /\d{4}-\d{2}-\d{2}/.exec(saved.summary?.title || '')?.[0];
    return isoDate ? { ...cfg, isoDate } : cfg;
  }

  function resolveDailyProgressEntry(state, didWin, myScore) {
    if (!state) return null;
    const todayIso = localTodayIso();
    if (state.modeFamily === 'DAILY_MATCH') {
      return {
        isoDate: state.dailyIsoDate || todayIso,
        key: 'DAILY_MATCH',
        score: Number(myScore) || 0,
        stars: didWin ? 3 : 1,
        won: Boolean(didWin)
      };
    }
    if (state.modeFamily === 'DAILY_PUZZLE' && state.dailyPuzzle?.attempt?.isValid) {
      return {
        isoDate: state.dailyPuzzle.isoDate || todayIso,
        key: 'DAILY_PUZZLE',
        score: Number(state.dailyPuzzle.attempt.score) || 0,
        stars: Math.max(0, Math.min(3, Number(state.dailyPuzzle.attempt.stars) || 0))
      };
    }
    if (state.modeFamily === 'GRIDLOCK' && state.gridlock) {
      const preset = String(state.gridlock.sizePreset || 'MEDIUM').toUpperCase();
      return {
        isoDate: state.gridlock.isoDate || todayIso,
        key: `GRIDLOCK_${preset}`,
        score: Number(state.gridlock.totalScore) || Number(myScore) || 0,
        stars: Math.max(0, Math.min(3, Number(state.gridlock.stars) || 0))
      };
    }
    if (state.modeFamily === 'DAILY_BRIDGE' && state.bridge) {
      return {
        isoDate: state.bridge.isoDate || todayIso,
        key: 'DAILY_BRIDGE',
        score: Number(myScore) || 0,
        stars: Math.max(0, Math.min(3, Number(state.bridge.stars) || 0)),
        connected: Boolean(state.bridge.isConnected)
      };
    }
    if (state.modeFamily === 'DAILY_BOARD_CLEAR' && state.boardClear) {
      return {
        isoDate: state.boardClear.isoDate || todayIso,
        key: 'DAILY_BOARD_CLEAR',
        score: Number(myScore) || 0,
        stars: Math.max(0, Math.min(3, Number(state.boardClear.stars) || 0)),
        clearedPercent: Number(state.boardClear.clearedPercent) || 0
      };
    }
    return null;
  }

  function recordDailyProgress(state, didWin, myScore) {
    const entry = resolveDailyProgressEntry(state, didWin, myScore);
    if (!entry) return;
    if (!dailyProgressByDate[entry.isoDate] || typeof dailyProgressByDate[entry.isoDate] !== 'object') {
      dailyProgressByDate[entry.isoDate] = {};
    }
    const prev = dailyProgressByDate[entry.isoDate][entry.key] || null;
    dailyProgressByDate[entry.isoDate][entry.key] = {
      completed: true,
      bestScore: Math.max(Number(prev?.bestScore) || 0, entry.score),
      stars: Math.max(Number(prev?.stars) || 0, entry.stars),
      won: Boolean(prev?.won || entry.won),
      connected: Boolean(prev?.connected || entry.connected),
      clearedPercent: Math.max(Number(prev?.clearedPercent) || 0, Number(entry.clearedPercent) || 0)
    };
    saveDailyProgress();
  }

  function formatDailyStars(stars) {
    const clamped = Math.max(0, Math.min(3, Number(stars) || 0));
    return clamped > 0 ? `${'★'.repeat(clamped)}${'☆'.repeat(3 - clamped)}` : '✓';
  }

  function renderDailyProgressBadges(todayIso) {
    const today = (dailyProgressByDate && dailyProgressByDate[todayIso]) || {};

    const dailyMatch = today.DAILY_MATCH;
    const matchPill = el('home-daily-progress-pill');
    const dailyMeta = el('home-daily-meta');
    if (matchPill) {
      if (dailyMatch?.completed) {
        matchPill.textContent = dailyMatch.won
          ? `✓ Won · ${dailyMatch.bestScore} pts`
          : `✓ Played · ${dailyMatch.bestScore} pts`;
        matchPill.classList.remove('hidden');
      } else {
        matchPill.textContent = '';
        matchPill.classList.add('hidden');
      }
    }
    if (dailyMeta) {
      dailyMeta.textContent = dailyMatch?.completed
        ? `Completed today (best: ${dailyMatch.bestScore} pts). Replay anytime to beat your score.`
        : 'Same seeded rack & board for everyone today.';
    }

    const dailyKeys = [
      'DAILY_PUZZLE',
      'GRIDLOCK_SMALL',
      'GRIDLOCK_MEDIUM',
      'GRIDLOCK_LARGE',
      'DAILY_BRIDGE',
      'DAILY_BOARD_CLEAR'
    ];
    for (const key of dailyKeys) {
      const btn = document.querySelector(`[data-quick-launch="${key}"]`);
      if (!btn) continue;
      if (!btn.dataset.baseLabel) {
        btn.dataset.baseLabel = englishText(btn).trim();
      }
      const rec = today[key];
      const baseLabel = btn.dataset.baseLabel;
      btn.textContent = '';
      if (rec?.completed) {
        const isGridlockBtn = key.startsWith('GRIDLOCK_');
        btn.classList.toggle('daily-quick-btn-wrap', !isGridlockBtn);
        const labelSpan = document.createElement('span');
        labelSpan.textContent = baseLabel;
        const badge = document.createElement('span');
        badge.className = 'daily-done-badge';
        badge.setAttribute('data-daily-badge', key);
        const starsText = formatDailyStars(rec.stars);
        badge.textContent = isGridlockBtn
          ? `${starsText} ${rec.bestScore}`
          : `${starsText} · ${rec.bestScore} pts`;
        btn.appendChild(labelSpan);
        btn.appendChild(badge);
      } else {
        btn.classList.remove('daily-quick-btn-wrap');
        btn.textContent = baseLabel;
      }
    }
  }

  function isReplayExportableMode(modeFamily) {
    return !['GRIDLOCK', 'RACK_PRACTICE', 'DAILY_PUZZLE', 'DAILY_BOARD_CLEAR'].includes(modeFamily);
  }

  function triggerBrowserDownload(filename, content, mimeType) {
    try {
      if (typeof Blob === 'function' && typeof URL !== 'undefined' && typeof URL.createObjectURL === 'function') {
        const blob = new Blob([content], { type: mimeType });
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = filename;
        link.style.display = 'none';
        document.body.appendChild(link);
        link.click();
        document.body.removeChild(link);
        setTimeout(() => {
          try { URL.revokeObjectURL(url); } catch {}
        }, 1000);
        return true;
      }
    } catch {}
    return false;
  }

  function exportCurrentMatchReplay(format = 'html') {
    closeMatchOverflowMenu();
    if (!matchState || !wasm || typeof wasm.exportMatchReplay !== 'function') return null;
    if (isMultiplayerGuest()) {
      setCommentary(null, 'Only the room host can export this match.');
      return null;
    }
    if (!isReplayExportableMode(matchState.modeFamily)) {
      setCommentary(null, 'Replay export is not available for this mode.');
      return null;
    }
    const res = callJson(wasm.exportMatchReplay);
    if (!res.ok) {
      setCommentary(null, res.error || 'Could not export match replay.');
      return null;
    }
    const isJson = format === 'json';
    const filename = isJson ? res.jsonFilename : res.htmlFilename;
    const content = isJson ? res.json : res.html;
    const mime = isJson ? 'application/json;charset=utf-8' : 'text/html;charset=utf-8';
    triggerBrowserDownload(filename, content, mime);
    window.__lastReplayExport = { format: isJson ? 'json' : 'html', filename, content, turnCount: res.turnCount };
    const label = isJson ? 'match JSON' : 'interactive HTML replay';
    setCommentary('Replay Export', `Exported ${label} (${filename}).`);
    announceToScreenReader(`Exported ${label}.`);
    return window.__lastReplayExport;
  }

  function registerServiceWorker() {
    try {
      if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) return;
      const proto = window.location?.protocol || '';
      const host = window.location?.hostname || '';
      const isSecureOrigin = proto === 'https:' || host === 'localhost' || host === '127.0.0.1';
      if (!isSecureOrigin) return;
      navigator.serviceWorker.register('./sw.js').catch(() => {});
    } catch {}
  }

  function allAvailableRulesets() {
    const builtIns = (catalog?.presets || [])
      .filter((p) => p.id !== 'SHIFTY_BOARD')
      .map((p) => ({ ...p, isCustom: false }));
    return [...builtIns, ...customRulesets];
  }

  function findRulesetById(id) {
    const all = allAvailableRulesets();
    return all.find((r) => r.id === id) || all[0] || null;
  }

  function formatTopologyLabel(wrapH, wrapV) {
    if (wrapH && wrapV) return 'Torus';
    if (wrapH) return 'Side-wrap';
    if (wrapV) return 'Vertical-wrap';
    return 'Flat';
  }

  function formatBonusKindLabel(kind) {
    switch (String(kind || 'SCALED_CLASSIC').toUpperCase()) {
      case 'REPEATING_GEOMETRIC': return 'Geometric';
      case 'SYMMETRIC_RANDOM': return 'Sym. Random';
      case 'FULLY_RANDOM': return 'Random';
      case 'CUSTOM': return 'Custom Board';
      default: return 'Standard';
    }
  }

  function formatRulesetSpec(r) {
    if (!r) return '15×15 • Flat • 7 tiles';
    const w = Number(r.width || r.boardWidth) || 15;
    const h = Number(r.height || r.boardHeight) || 15;
    const parts = [`${w}×${h}`, formatTopologyLabel(!!r.wrapH, !!r.wrapV), `${Number(r.rackSize) || 7} tiles`];
    if (r.bonusKind && r.bonusKind !== 'SCALED_CLASSIC' && r.bonusKind !== 'SCALED_STANDARD') {
      parts.push(formatBonusKindLabel(r.bonusKind));
    }
    if (Array.isArray(r.customTileDistribution) && r.customTileDistribution.length > 0) {
      parts.push('Custom tiles');
    }
    if (Number(r.shiftyIntervalTurns) > 0) parts.push(`Shifty ${r.shiftyIntervalTurns}t`);
    if (r.allowReverseH || r.allowReverseV) {
      parts.push(r.allowReverseH && r.allowReverseV ? '→↓←↑' : (r.allowReverseH ? '→↓←' : '→↓↑'));
    }
    if (r.doubleBidirectionalWords) parts.push('↔×2');
    if (r.triplePalindromeWords) parts.push('×3');
    if (r.allowStealBlank) parts.push('Steal Blank');
    if (r.mysteryBonusSquares) parts.push('Mystery');
    if (r.clockMode === 'PER_TURN') {
      parts.push(`${Number(r.perTurnSeconds) || 60}s/turn`);
    } else if (r.clockMode === 'CHESS_CLOCK') {
      parts.push(`${Math.max(1, Math.round((Number(r.chessTotalSeconds) || 1500) / 60))}m clock`);
    }
    if (r.freePlayHonorRules) {
      parts.push('Free-Play');
    } else if (r.challengePolicy === 'DOUBLE_CHALLENGE') {
      parts.push('Double Challenge');
    } else if (r.challengePolicy === 'FIVE_POINT_PENALTY') {
      parts.push('5-pt Penalty');
    }
    return parts.join(' • ');
  }

  function syncPresetSelectors() {
    const all = allAvailableRulesets();
    if (!all.length) return;
    const presetTargets = [el('cfg-preset'), el('mp-host-preset'), el('mp-lobby-preset')];
    for (const sel of presetTargets) {
      if (!sel) continue;
      const prev = sel.value || lastMatchConfig.preset || 'STANDARD';
      const fallback = all.some((r) => r.id === prev) ? prev : (all.some((r) => r.id === lastMatchConfig.preset) ? lastMatchConfig.preset : 'STANDARD');
      populateSelectOptions(sel, all, 'id', (p) => (p.isCustom ? `${p.name} (Custom)` : p.name), fallback);
    }
  }

  function closeMatchOverflowMenu() {
    const menu = el('match-overflow-menu');
    const btn = el('btn-match-menu');
    if (menu) menu.classList.add('hidden');
    if (btn) btn.setAttribute('aria-expanded', 'false');
  }

  // ---- App language ----
  // The page and the engine write English. For another language this swaps each English text on the page for its
  // translation in i18n/<code>.json, whose keys are the English texts. {0} {1} in a key stand for any words and
  // {n} {m} {k} for numbers. A text without a translation stays English.
  const UI_LANGUAGES = [
    ['en', 'English'], ['es', 'Español'], ['fr', 'Français'], ['de', 'Deutsch'], ['it', 'Italiano'],
    ['pt', 'Português'], ['nl', 'Nederlands'], ['pl', 'Polski'], ['sv', 'Svenska'], ['el', 'Ελληνικά'],
    ['ru', 'Русский'], ['uk', 'Українська'], ['zh', '简体中文'], ['yue', '粵語']
  ];
  const UI_LANGUAGE_KEY = 'cw-ui-language';
  const TRANSLATED_ATTRIBUTES = ['aria-label', 'title', 'placeholder', 'alt'];
  let uiLanguage = 'en';
  let uiLanguageEpoch = 0;
  let uiExact = null;
  let uiFolded = new Map(); // The same texts in lower case, for a heading and a label that differ only in capitals
  let uiPatterns = [];
  let uiObserver = null;
  const uiCache = new Map();
  // English texts that had no translation, kept so the tests can name them.
  const uiMissing = new Set();
  const uiOriginals = new WeakMap(); // Text node or element -> what was written there in English, and what we put there

  function pickUiLanguage(wanted, browserLanguages) {
    const known = UI_LANGUAGES.map(([code]) => code);
    if (known.includes(wanted)) return wanted;
    for (const tag of browserLanguages || []) {
      const lower = String(tag || '').toLowerCase();
      if (/^(yue|zh-(.*-)?(hk|mo))\b/.test(lower)) return 'yue';
      const base = lower.split('-')[0];
      if (known.includes(base)) return base;
    }
    return 'en';
  }

  function setUiDictionary(dict) {
    uiExact = dict ? new Map(Object.entries(dict)) : null;
    uiFolded = new Map(Object.entries(dict || {}).map(([key, value]) => [key.toLowerCase(), value]));
    uiPatterns = [];
    uiCache.clear();
    uiMissing.clear();
    for (const [key, value] of Object.entries(dict || {})) {
      if (!/\{\w\}/.test(key)) continue;
      const names = [];
      const source = key.split(/(\{\w\})/).map((part) => {
        const name = /^\{(\w)\}$/.exec(part)?.[1];
        if (!name) return part.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
        names.push(name);
        return /\d/.test(name) ? '(.+?)' : '([\\d.,/:+−×%-]+(?: / \\d+)?)';
      }).join('');
      uiPatterns.push({ regex: new RegExp(`^${source}$`, 's'), names, value, weight: key.replace(/\{\w\}/g, '').length });
    }
    uiPatterns.sort((a, b) => b.weight - a.weight);
  }

  /** The translation of [text], or null when there is none for any part of it. */
  function findTranslation(text, depth = 0) {
    const exact = uiExact.get(text);
    if (exact !== undefined) return exact;
    if (depth > 4 || !/[A-Za-z]{2}/.test(text)) return null;
    // A word in capitals may be a word played on the board, so only texts with small letters are matched loosely.
    const folded = /[a-z]/.test(text) ? uiFolded.get(text.toLowerCase()) : undefined;
    if (folded !== undefined) return folded;

    // Marks around a text, such as "✓ Won" or "play word ·", stay as they are.
    const marked = /^([^\p{L}\p{N}"'({[]+\s)?(.*?)(\s?[·:])?$/su.exec(text);
    if (marked && (marked[1] || marked[3])) {
      const inner = findTranslation(marked[2], depth + 1);
      if (inner !== null) return `${marked[1] || ''}${inner}${marked[3] || ''}`;
    }
    for (const { regex, names, value } of uiPatterns) {
      const match = regex.exec(text);
      if (!match) continue;
      return value.replace(/\{(\w)\}/g, (whole, name) => {
        const at = names.indexOf(name);
        if (at < 0) return whole;
        return findTranslation(match[at + 1], depth + 1) ?? match[at + 1];
      });
    }
    // Two texts side by side, where either may have a translation.
    const inTwo = (match) => {
      const left = match && findTranslation(match[1], depth + 1);
      const right = match && findTranslation(match[3], depth + 1);
      if ((left ?? right ?? null) === null) return null;
      return `${left ?? match[1]}${match[2]}${right ?? match[3]}${match[4]}`;
    };
    const inParts = (separator) => {
      const parts = text.split(separator);
      const found = parts.map((part) => (parts.length > 1 ? findTranslation(part, depth + 1) : null));
      return found.some((part) => part !== null) ? parts.map((part, i) => found[i] ?? part).join(separator) : null;
    };
    return inParts(' · ') ?? inParts(' • ')
      ?? inTwo(/^([^:]{1,60})(: )(.+)()$/s.exec(text)) // "Hanna: Passed turn."
      ?? inParts(', ')
      ?? inTwo(/^(\d+×\d+)( )(.+)()$/s.exec(text)) // "11×11 Medium"
      ?? inTwo(/^(.+)( \()([^()]+)(\))$/s.exec(text)) // "Standard (Custom)"
      ?? withoutLastMark(text, depth);
  }

  /** "Match started." and "Match started!" are translated as "Match started", with the mark put back. */
  function withoutLastMark(text, depth) {
    const [, core, mark] = /^(.*[^.!])([.!])$/s.exec(text) || [];
    const found = core ? findTranslation(core, depth + 1) : null;
    if (found === null) return null;
    return found + (/^(zh|yue)$/.test(uiLanguage) ? { '.': '。', '!': '！' }[mark] : mark);
  }

  function translate(text) {
    if (!uiExact || !text) return text;
    let result = uiCache.get(text);
    if (result === undefined) {
      const [, before, core, after] = /^(\s*)(.*?)(\s*)$/s.exec(text);
      const words = core.replace(/\s+/g, ' ');
      const found = words ? findTranslation(words) : null;
      if (found === null && /[a-z]{3}/.test(words)) uiMissing.add(words);
      result = found === null ? text : before + found + after;
      if (uiCache.size > 4000) uiCache.clear();
      uiCache.set(text, result);
    }
    return result;
  }

  /** What the page last wrote in English where [current] now stands. */
  function englishAt(node, slot, current) {
    const saved = uiOriginals.get(node)?.[slot];
    return saved && saved.shown === current ? saved.english : current;
  }

  function translateSlot(node, slot, current, write) {
    const english = englishAt(node, slot, current);
    const shown = translate(english);
    if (shown !== current) write(shown);
    if (shown === english) return;
    const saved = uiOriginals.get(node) || {};
    saved[slot] = { english, shown };
    uiOriginals.set(node, saved);
  }

  function keepsOwnLanguage(element) {
    return Boolean(element?.closest?.('[translate="no"], script, style, textarea'));
  }

  function translateElementAttributes(element) {
    for (const name of TRANSLATED_ATTRIBUTES) {
      const value = element.getAttribute(name);
      if (value) translateSlot(element, name, value, (shown) => element.setAttribute(name, shown));
    }
  }

  function translateTree(root) {
    if (root.nodeType === 3) {
      if (!keepsOwnLanguage(root.parentElement)) {
        translateSlot(root, 'text', root.data, (shown) => { root.data = shown; });
      }
      return;
    }
    if (root.nodeType !== 1 || keepsOwnLanguage(root)) return;
    translateElementAttributes(root);
    for (let child = root.firstChild; child; child = child.nextSibling) translateTree(child);
  }

  function onPageChanged(changes) {
    for (const change of changes) {
      if (change.type === 'childList') {
        for (const node of change.addedNodes) if (node.isConnected) translateTree(node);
      } else if (change.type === 'characterData') {
        translateTree(change.target);
      } else if (!keepsOwnLanguage(change.target)) {
        translateElementAttributes(change.target);
      }
    }
    // Forget the changes made just now by the translation itself.
    uiObserver?.takeRecords();
  }

  /** The English text of [node], for code that reads a label back from the page. */
  function englishText(node) {
    if (!uiExact) return node.textContent || '';
    return Array.from(node.childNodes || [], (child) =>
      (child.nodeType === 3 ? englishAt(child, 'text', child.data) : englishText(child))).join('');
  }

  function englishAttribute(node, name) {
    const value = node?.getAttribute?.(name) ?? null;
    return value === null ? null : englishAt(node, name, value);
  }

  function savedUiLanguage() {
    try { return localStorage.getItem(UI_LANGUAGE_KEY) || 'auto'; } catch { return 'auto'; }
  }

  async function applyUiLanguage(wanted = savedUiLanguage()) {
    const epoch = ++uiLanguageEpoch;
    const languages = typeof navigator === 'undefined' ? [] : (navigator.languages || [navigator.language]);
    let code = pickUiLanguage(wanted, languages);
    let dict = null;
    if (code !== 'en') {
      try {
        const res = await fetch(`./i18n/${code}.json`);
        if (!res.ok) throw new Error(String(res.status));
        dict = await res.json();
      } catch {
        // The game still works in English, for example on a page hosted by an older app.
        code = 'en';
      }
      if (epoch !== uiLanguageEpoch) return;
    }
    if (code === uiLanguage) return;
    uiLanguage = code;
    setUiDictionary(dict);
    document.documentElement.setAttribute('lang', code);
    uiObserver?.disconnect();
    uiObserver = null;
    translateTree(document.documentElement);
    if (dict) {
      uiObserver = new MutationObserver(onPageChanged);
      uiObserver.observe(document.documentElement, {
        childList: true, characterData: true, subtree: true, attributes: true, attributeFilter: TRANSLATED_ATTRIBUTES
      });
    }
  }

  function bindUiLanguageSetting() {
    const select = el('display-ui-language');
    if (!select) return;
    for (const [code, name] of UI_LANGUAGES) {
      const option = document.createElement('option');
      option.value = code;
      option.textContent = name;
      option.setAttribute('lang', code);
      option.setAttribute('translate', 'no');
      select.appendChild(option);
    }
    select.value = savedUiLanguage();
    select.addEventListener('change', () => {
      try { localStorage.setItem(UI_LANGUAGE_KEY, select.value); } catch {}
      applyUiLanguage(select.value);
    });
  }

  function announceToScreenReader(message) {
    const node = el('a11y-announcer');
    if (!node || !message) return;
    node.textContent = '';
    node.textContent = String(message);
  }

  function setActiveScreen(screen) {
    activeScreen = screen === 'match' ? 'match' : 'home';
    closeMatchOverflowMenu();
    el('screen-home')?.classList.toggle('hidden', activeScreen !== 'home');
    el('screen-match')?.classList.toggle('hidden', activeScreen !== 'match');
    document.documentElement?.classList?.toggle('home-viewport-locked', activeScreen === 'home');
    document.body?.classList?.toggle('home-viewport-locked', activeScreen === 'home');
    const skipLink = el('skip-to-main');
    if (skipLink) {
      skipLink.setAttribute('href', activeScreen === 'match' ? '#match-main-content' : '#home-main-content');
    }
    if (activeScreen === 'home') {
      if (typeof window.scrollTo === 'function') {
        window.scrollTo(0, 0);
      }
      ensureTickerRunning();
      renderHomeScreen();
    } else {
      ensureTickerRunning();
      layoutBoardView();
    }
    scheduleHistorySync();
  }

  // ---- Browser Back ----
  // Each layer above Home (the match, then every open window) has one browser history entry, so Back
  // closes the top window, then leaves the match for Home, and only then leaves the site. An entry
  // records how many layers were open when it was added.
  let historyDepth = 0;
  let historySyncQueued = false;
  let historyTraversing = false;

  function supportsHistory() {
    return typeof window.history?.pushState === 'function';
  }

  function openLayerCount() {
    return (activeScreen === 'match' ? 1 : 0) + getOpenModals().length;
  }

  function initBrowserHistory() {
    if (!supportsHistory()) return;
    // After a reload the page starts at Home again, but the entries of the layers that were open are still below
    // this one. Keeping their count lets the next sync step back over them, so Back at Home leaves the site.
    historyDepth = Number(window.history.state?.cwDepth) || 0;
    window.history.replaceState({ ...(window.history.state || {}), cwDepth: historyDepth }, '');
    window.addEventListener('popstate', handleHistoryPop);
  }

  // Waits for the current event to finish, so closing one window and opening another is one change.
  function scheduleHistorySync() {
    if (historySyncQueued || !supportsHistory()) return;
    historySyncQueued = true;
    setTimeout(() => {
      historySyncQueued = false;
      syncBrowserHistory();
    }, 0);
  }

  function syncBrowserHistory() {
    if (historyTraversing) return;
    const wanted = openLayerCount();
    while (historyDepth < wanted) {
      historyDepth += 1;
      window.history.pushState({ cwDepth: historyDepth }, '');
    }
    if (historyDepth > wanted) {
      historyTraversing = true;
      window.history.go(wanted - historyDepth);
    }
  }

  function handleHistoryPop(ev) {
    if (typeof ev.state?.cwDepth !== 'number') {
      // An in-page link such as "Skip to main content" added this entry; it belongs to the open layer.
      window.history.replaceState({ cwDepth: historyDepth }, '');
      return;
    }
    historyDepth = ev.state.cwDepth;
    if (historyTraversing) {
      historyTraversing = false;
    } else {
      while (openLayerCount() > historyDepth && closeTopLayer()) { /* one layer per step */ }
    }
    // Puts entries back for a layer that couldn't be closed, and undoes Forward to a closed one.
    scheduleHistorySync();
  }

  function closeTopLayer() {
    const topModal = getTopOpenModal();
    if (topModal) {
      if (!DISMISSIBLE_MODAL_IDS.includes(topModal.id)) return false;
      closeModal(topModal.id);
      return true;
    }
    if (activeScreen !== 'match') return false;
    setActiveScreen('home');
    return true;
  }

  function setActiveHomeTab(tabId) {
    const legacy = { compete: 'daily', progress: 'you', tools: 'you' };
    const wanted = legacy[tabId] || tabId;
    const valid = ['play', 'daily', 'you'].includes(wanted) ? wanted : 'play';
    activeHomeTab = valid;
    for (const id of ['play', 'daily', 'you']) {
      el(`home-tab-${id}`)?.classList.toggle('hidden', id !== valid);
    }
    document.querySelectorAll('[data-home-tab]').forEach((btn) => {
      const isAct = btn.dataset.homeTab === valid;
      btn.classList.toggle('active', isAct);
      if (isAct) btn.setAttribute('aria-current', 'page');
      else btn.removeAttribute('aria-current');
    });
    const homeMain = el('home-main-content');
    if (homeMain) homeMain.scrollTop = 0;
    if (typeof window.scrollTo === 'function') {
      window.scrollTo(0, 0);
    }
  }

  function normalizeModeId(raw) {
    const norm = String(raw || '').trim().toUpperCase() || 'STANDARD';
    return norm === 'CLEAR_THE_BAG' ? 'CLEAR_BAG' : norm;
  }

  function catalogMode(modeId) {
    const norm = normalizeModeId(modeId);
    if (!catalog?.modes) return null;
    if (norm.startsWith('GRIDLOCK')) {
      return catalog.modes.find((m) => m.id === 'GRIDLOCK_MEDIUM') || null;
    }
    return catalog.modes.find((m) => m.id === norm) || null;
  }

  function catalogItem(typeName) {
    return catalog?.items?.find((it) => it.type === typeName) || null;
  }

  function catalogSortModes() {
    return catalog?.sortModes?.length
      ? catalog.sortModes
      : [{ id: 'SHUFFLE', label: 'Shuffle' }];
  }

  function itemDisplayName(itemOrType) {
    if (itemOrType && typeof itemOrType === 'object' && itemOrType.name) return itemOrType.name;
    const typeName = typeof itemOrType === 'string' ? itemOrType : itemOrType?.type;
    const meta = catalogItem(typeName);
    if (meta?.name) return meta.name;
    return String(typeName || 'Item')
      .toLowerCase()
      .split('_')
      .map((s) => s.charAt(0).toUpperCase() + s.slice(1))
      .join(' ');
  }

  function itemDescription(itemOrType) {
    if (itemOrType && typeof itemOrType === 'object' && itemOrType.description) return itemOrType.description;
    const typeName = typeof itemOrType === 'string' ? itemOrType : itemOrType?.type;
    return catalogItem(typeName)?.description || 'Activate this tactical item.';
  }

  function loadDisplayPrefs() {
    try {
      const raw = localStorage.getItem('cw-display-prefs');
      if (!raw) {
        if (typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)')?.matches) {
          displayPrefs = { ...DEFAULT_DISPLAY_PREFS, reduceMotion: true };
          document.documentElement.dataset.reduceMotion = 'true';
        }
        return;
      }
      const parsed = JSON.parse(raw);
      if (parsed && typeof parsed === 'object') {
        const parsedScale = Number(parsed.fontScale);
        displayPrefs = {
          highContrast: Boolean(parsed.highContrast),
          boardTheme: String(parsed.boardTheme || DEFAULT_DISPLAY_PREFS.boardTheme),
          tileTheme: String(parsed.tileTheme || DEFAULT_DISPLAY_PREFS.tileTheme),
          colorVision: String(parsed.colorVision || DEFAULT_DISPLAY_PREFS.colorVision),
          readingFont: String(parsed.readingFont || DEFAULT_DISPLAY_PREFS.readingFont),
          fontScale: [1, 1.25, 1.5, 1.8].includes(parsedScale) ? parsedScale : 1,
          showCoords: Boolean(parsed.showCoords),
          bonusPatterns: Boolean(parsed.bonusPatterns),
          reduceMotion: Boolean(parsed.reduceMotion),
          easyRead: Boolean(parsed.easyRead)
        };
      }
    } catch {}
  }

  function saveDisplayPrefs() {
    try {
      localStorage.setItem('cw-display-prefs', JSON.stringify(displayPrefs));
    } catch {}
  }

  let selectedColorMode = 'dark';
  let activeDisplayPreset = null;

  function resolveEffectiveTheme(mode) {
    if (mode === 'system') {
      const prefersLight = typeof window !== 'undefined' && Boolean(window.matchMedia?.('(prefers-color-scheme: light)')?.matches);
      return prefersLight ? 'light' : 'dark';
    }
    return mode === 'light' ? 'light' : 'dark';
  }

  function setColorMode(mode) {
    const nextPref = mode === 'system' ? 'system' : (mode === 'light' ? 'light' : 'dark');
    selectedColorMode = nextPref;
    const effective = resolveEffectiveTheme(nextPref);
    document.documentElement.dataset.theme = effective;
    applyThemeTokens(effective);
    try { localStorage.setItem('cw-theme', nextPref); } catch {}
  }

  function applyDisplayPreset(presetId) {
    activeDisplayPreset = presetId;
    switch (presetId) {
      case 'LOW_VISION':
        displayPrefs = {
          ...displayPrefs,
          highContrast: true,
          bonusPatterns: true,
          showCoords: true,
          readingFont: 'HYPERLEGIBLE',
          fontScale: 1.5,
          easyRead: false
        };
        break;
      case 'SCREEN_READER':
        displayPrefs = {
          ...displayPrefs,
          reduceMotion: true,
          bonusPatterns: true,
          showCoords: true,
          easyRead: false
        };
        break;
      case 'MOTOR_ONE_HANDED':
        displayPrefs = {
          ...displayPrefs,
          reduceMotion: true,
          fontScale: 1.25,
          easyRead: false
        };
        break;
      case 'DEAF_HOH':
        displayPrefs = {
          ...displayPrefs,
          bonusPatterns: true,
          showCoords: true,
          easyRead: false
        };
        break;
      case 'FOCUS_CALM':
        displayPrefs = {
          ...displayPrefs,
          reduceMotion: true,
          readingFont: 'HYPERLEGIBLE',
          bonusPatterns: false,
          easyRead: false
        };
        break;
      default:
        return;
    }
    saveDisplayPrefs();
    applyThemeTokens(document.documentElement.dataset.theme || 'dark');
    if (matchState?.board) renderBoardCoordinates(matchState.board.width, matchState.board.height);
  }

  function hexRelativeLuminance(hex) {
    const clean = String(hex || '').replace('#', '').trim();
    if (clean.length !== 6) return 0.9;
    const lin = (c) => {
      const v = c / 255;
      return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    };
    const r = parseInt(clean.slice(0, 2), 16);
    const g = parseInt(clean.slice(2, 4), 16);
    const b = parseInt(clean.slice(4, 6), 16);
    if (Number.isNaN(r) || Number.isNaN(g) || Number.isNaN(b)) return 0.9;
    return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
  }

  function applyThemeTokens(themeName) {
    const tokens = catalog?.themeTokens;
    if (!tokens) return;
    const isDark = themeName !== 'light';
    const hc = Boolean(displayPrefs.highContrast);
    const root = document.documentElement;
    const rootStyle = root.style;

    root.dataset.highContrast = hc ? 'true' : 'false';
    root.dataset.bonusPatterns = displayPrefs.bonusPatterns ? 'true' : 'false';
    root.dataset.boardTheme = displayPrefs.boardTheme;
    root.dataset.tileTheme = displayPrefs.tileTheme;
    root.dataset.reduceMotion = displayPrefs.reduceMotion ? 'true' : 'false';
    const scaleVal = Number(displayPrefs.fontScale) || 1;
    rootStyle.setProperty('--ui-font-scale', String(scaleVal));
    rootStyle.fontSize = `${Math.round(scaleVal * 100)}%`;

    const schemeKey = hc ? (isDark ? 'hcDark' : 'hcLight') : (isDark ? 'dark' : 'light');
    const scheme = tokens.schemes?.[schemeKey] || (isDark ? tokens.dark : tokens.light);
    if (scheme) {
      rootStyle.setProperty('--primary', scheme.primary);
      rootStyle.setProperty('--on-primary', scheme.onPrimary);
      if (scheme.primaryContainer) rootStyle.setProperty('--primary-container', scheme.primaryContainer);
      if (scheme.onPrimaryContainer) rootStyle.setProperty('--on-primary-container', scheme.onPrimaryContainer);
      rootStyle.setProperty('--secondary', scheme.secondary);
      rootStyle.setProperty('--on-secondary', scheme.onSecondary);
      if (scheme.secondaryContainer) rootStyle.setProperty('--secondary-container', scheme.secondaryContainer);
      if (scheme.onSecondaryContainer) rootStyle.setProperty('--on-secondary-container', scheme.onSecondaryContainer);
      if (scheme.tertiary) rootStyle.setProperty('--tertiary', scheme.tertiary);
      if (scheme.onTertiary) rootStyle.setProperty('--on-tertiary', scheme.onTertiary);
      rootStyle.setProperty('--danger', scheme.danger || scheme.error);
      if (scheme.onError) rootStyle.setProperty('--on-danger', scheme.onError);
      rootStyle.setProperty('--bg', scheme.bg);
      rootStyle.setProperty('--bg-panel', scheme.panel);
      if (scheme.surfaceVariant) {
        rootStyle.setProperty('--bg-elevated', scheme.surfaceVariant);
        rootStyle.setProperty('--surface-variant', scheme.surfaceVariant);
      }
      if (scheme.boardBackdrop) rootStyle.setProperty('--board-backdrop', scheme.boardBackdrop);
      rootStyle.setProperty('--text', scheme.text);
      rootStyle.setProperty('--text-muted', scheme.textMuted);
      if (scheme.outline) rootStyle.setProperty('--outline', scheme.outline);
      if (scheme.outlineVariant) {
        rootStyle.setProperty('--outline-variant', scheme.outlineVariant);
        rootStyle.setProperty('--border', scheme.outlineVariant);
      }
    }

    // Board Theme + Monochrome / High Contrast empty-cell & grid-line resolution (mirrors Android BoardPalette)
    const boardSpec = tokens.boardThemes?.find((b) => b.id === displayPrefs.boardTheme) || tokens.boardThemes?.[0];
    let emptyCellHex = scheme?.cell || (isDark ? '#1e232a' : '#ece9e1');
    let gridLineHex = scheme?.gridLine || (isDark ? '#667285' : '#878175');
    if (displayPrefs.colorVision === 'MONOCHROME') {
      emptyCellHex = isDark ? '#1a1a1a' : '#f2f2f2';
    } else if (!hc && boardSpec) {
      emptyCellHex = isDark ? boardSpec.emptyCellDark : boardSpec.emptyCellLight;
    }
    if (!hc && boardSpec) {
      gridLineHex = isDark ? boardSpec.gridLineDark : boardSpec.gridLineLight;
    }
    rootStyle.setProperty('--bg-cell', emptyCellHex);
    rootStyle.setProperty('--grid-line', gridLineHex);

    // Bonus square palette (Color Vision + High Contrast)
    const paletteEntry = tokens.bonusPalettes?.find((p) => p.id === displayPrefs.colorVision) || tokens.bonusPalettes?.[0];
    const bonusSet = paletteEntry ? (hc ? paletteEntry.highContrast : paletteEntry.standard) : tokens.bonus;
    if (bonusSet) {
      rootStyle.setProperty('--bonus-tw', bonusSet.tw);
      rootStyle.setProperty('--bonus-dw', bonusSet.dw);
      rootStyle.setProperty('--bonus-tl', bonusSet.tl);
      rootStyle.setProperty('--bonus-dl', bonusSet.dl);
      rootStyle.setProperty('--bonus-ql', bonusSet.ql);
      rootStyle.setProperty('--bonus-blocked', bonusSet.blocked);
      if (bonusSet.mystery) rootStyle.setProperty('--bonus-mystery', bonusSet.mystery);
      rootStyle.setProperty('--bonus-start', bonusSet.start);
    }

    // Tile Theme + Draft / Last-Move shared tokens + WCAG-adapted blank tile ink/border
    const tileSpec = tokens.tileThemes?.find((t) => t.id === displayPrefs.tileTheme) || tokens.tileThemes?.[0];
    let activeTileFace = '#fff8e7';
    if (tileSpec) {
      activeTileFace = tileSpec.face;
      rootStyle.setProperty('--tile-face', tileSpec.face);
      rootStyle.setProperty('--tile-ink', tileSpec.ink);
      rootStyle.setProperty('--tile-border', tileSpec.border);
    } else if (tokens.tile) {
      activeTileFace = tokens.tile.face;
      rootStyle.setProperty('--tile-face', tokens.tile.face);
      rootStyle.setProperty('--tile-ink', tokens.tile.ink);
      if (tokens.tile.border) rootStyle.setProperty('--tile-border', tokens.tile.border);
    }
    const isDarkTileFace = hexRelativeLuminance(activeTileFace) < 0.35;
    rootStyle.setProperty('--tile-blank-ink', isDarkTileFace ? '#8cd3ff' : '#004c8c');
    rootStyle.setProperty('--tile-blank-border', isDarkTileFace ? '#8cd3ff' : '#004c8c');
    if (tokens.tile) {
      rootStyle.setProperty('--tile-draft-face', tokens.tile.draftFace);
      rootStyle.setProperty('--tile-last-face', tokens.tile.lastMoveFace);
      rootStyle.setProperty('--tile-last-border', tokens.tile.lastMoveBorder);
    }

    // Cursor dual-ring spotlight & status badges & rack wood
    if (tokens.cursor) {
      rootStyle.setProperty('--cursor-outer', tokens.cursor.outerRing);
      rootStyle.setProperty('--cursor-inner', tokens.cursor.innerRing);
      rootStyle.setProperty('--cursor-badge-bg', tokens.cursor.badgeBg);
      rootStyle.setProperty('--cursor-badge-fg', tokens.cursor.badgeFg);
    }
    if (tokens.badges) {
      rootStyle.setProperty('--badge-valid', hc ? tokens.badges.validHc : tokens.badges.valid);
      rootStyle.setProperty('--badge-warning', hc ? tokens.badges.warningHc : tokens.badges.warning);
      rootStyle.setProperty('--badge-error', hc ? tokens.badges.errorHc : tokens.badges.error);
    }
    if (tokens.rackWood) {
      rootStyle.setProperty('--rack-wood', tokens.rackWood.base);
      rootStyle.setProperty('--rack-lip', tokens.rackWood.lip);
    }

    // Reading font stack (Fraunces + Plus Jakarta Sans / Atkinson Hyperlegible / Lexend)
    const fontSpec = tokens.readingFonts?.find((f) => f.id === displayPrefs.readingFont) || tokens.readingFonts?.[0];
    if (fontSpec) {
      rootStyle.setProperty('--font-display', fontSpec.displayStack);
      rootStyle.setProperty('--font-body', fontSpec.bodyStack);
      rootStyle.setProperty('--reading-letter-spacing', `${fontSpec.letterSpacingEm || 0}em`);
    }

    syncDisplayModalUi();
  }

  function populateDisplayModal() {
    const tokens = catalog?.themeTokens;
    if (!tokens) return;

    const boardHost = el('display-board-themes');
    if (boardHost && Array.isArray(tokens.boardThemes)) {
      boardHost.textContent = '';
      for (const bt of tokens.boardThemes) {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'swatch-card';
        btn.dataset.boardThemeId = bt.id;

        const swatch = document.createElement('span');
        swatch.className = 'board-swatch-preview';
        const leftHalf = document.createElement('span');
        leftHalf.style.background = bt.swatchPrimary;
        const rightHalf = document.createElement('span');
        rightHalf.style.background = bt.swatchSecondary;
        swatch.appendChild(leftHalf);
        swatch.appendChild(rightHalf);

        const lbl = document.createElement('span');
        lbl.textContent = bt.label;

        btn.appendChild(swatch);
        btn.appendChild(lbl);
        btn.addEventListener('click', () => {
          displayPrefs.boardTheme = bt.id;
          saveDisplayPrefs();
          applyThemeTokens(document.documentElement.dataset.theme || 'dark');
        });
        boardHost.appendChild(btn);
      }
    }

    const tileHost = el('display-tile-themes');
    if (tileHost && Array.isArray(tokens.tileThemes)) {
      tileHost.textContent = '';
      for (const tt of tokens.tileThemes) {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'swatch-card';
        btn.dataset.tileThemeId = tt.id;

        const preview = document.createElement('span');
        preview.className = 'tile-swatch-preview';
        preview.style.background = tt.face;
        preview.style.color = tt.ink;
        preview.style.borderColor = tt.border;
        preview.textContent = 'W';

        const lbl = document.createElement('span');
        lbl.textContent = tt.label;

        btn.appendChild(preview);
        btn.appendChild(lbl);
        btn.addEventListener('click', () => {
          displayPrefs.tileTheme = tt.id;
          saveDisplayPrefs();
          applyThemeTokens(document.documentElement.dataset.theme || 'dark');
        });
        tileHost.appendChild(btn);
      }
    }

    const cvSelect = el('display-color-vision');
    if (cvSelect && Array.isArray(tokens.bonusPalettes)) {
      cvSelect.textContent = '';
      for (const p of tokens.bonusPalettes) {
        const opt = document.createElement('option');
        opt.value = p.id;
        opt.textContent = p.label;
        cvSelect.appendChild(opt);
      }
    }

    const fontSelect = el('display-reading-font');
    if (fontSelect && Array.isArray(tokens.readingFonts)) {
      fontSelect.textContent = '';
      for (const f of tokens.readingFonts) {
        const opt = document.createElement('option');
        opt.value = f.id;
        opt.textContent = f.label;
        fontSelect.appendChild(opt);
      }
    }

    syncDisplayModalUi();
  }

  function syncDisplayModalUi() {
    const pref = selectedColorMode || document.documentElement.dataset.theme || 'dark';
    const sysBtn = el('display-theme-system');
    const lightBtn = el('display-theme-light');
    const darkBtn = el('display-theme-dark');
    if (sysBtn) {
      sysBtn.classList.toggle('active', pref === 'system');
      sysBtn.setAttribute('aria-pressed', pref === 'system' ? 'true' : 'false');
    }
    if (lightBtn) {
      lightBtn.classList.toggle('active', pref === 'light');
      lightBtn.setAttribute('aria-pressed', pref === 'light' ? 'true' : 'false');
    }
    if (darkBtn) {
      darkBtn.classList.toggle('active', pref === 'dark');
      darkBtn.setAttribute('aria-pressed', pref === 'dark' ? 'true' : 'false');
    }

    document.querySelectorAll('[data-display-preset]').forEach((btn) => {
      const isAct = btn.dataset.displayPreset === activeDisplayPreset;
      btn.classList.toggle('active', isAct);
      btn.setAttribute('aria-pressed', isAct ? 'true' : 'false');
    });

    const easyCheck = el('display-easy-read');
    if (easyCheck) easyCheck.checked = Boolean(displayPrefs.easyRead);

    const hcCheck = el('display-high-contrast');
    if (hcCheck) hcCheck.checked = Boolean(displayPrefs.highContrast);

    const coordsCheck = el('display-show-coords');
    if (coordsCheck) coordsCheck.checked = Boolean(displayPrefs.showCoords);

    const patCheck = el('display-bonus-patterns');
    if (patCheck) patCheck.checked = Boolean(displayPrefs.bonusPatterns);

    const motionCheck = el('display-reduce-motion');
    if (motionCheck) motionCheck.checked = Boolean(displayPrefs.reduceMotion);

    const activeScale = Number(displayPrefs.fontScale) || 1;
    document.querySelectorAll('[data-display-scale]').forEach((btn) => {
      const isAct = Math.abs(Number(btn.dataset.displayScale) - activeScale) < 0.05;
      btn.classList.toggle('active', isAct);
      btn.setAttribute('aria-pressed', isAct ? 'true' : 'false');
    });

    const cvSelect = el('display-color-vision');
    if (cvSelect) cvSelect.value = displayPrefs.colorVision;

    const fontSelect = el('display-reading-font');
    if (fontSelect) fontSelect.value = displayPrefs.readingFont;

    const boardHost = el('display-board-themes');
    if (boardHost) {
      for (const btn of boardHost.children) {
        const sel = btn.dataset?.boardThemeId === displayPrefs.boardTheme;
        btn.classList.toggle('selected', sel);
        btn.setAttribute('aria-pressed', sel ? 'true' : 'false');
      }
    }
    const tileHost = el('display-tile-themes');
    if (tileHost) {
      for (const btn of tileHost.children) {
        const sel = btn.dataset?.tileThemeId === displayPrefs.tileTheme;
        btn.classList.toggle('selected', sel);
        btn.setAttribute('aria-pressed', sel ? 'true' : 'false');
      }
    }
  }

  function callJson(fn, ...args) {
    return JSON.parse(fn(...args));
  }

  function setLoadingMessage(text) {
    const node = el('loading-status');
    if (node) node.textContent = text;
  }

  async function decompressGzip(response) {
    if (typeof DecompressionStream === 'function' && response.body) {
      const ds = new DecompressionStream('gzip');
      const stream = response.body.pipeThrough(ds);
      return await new Response(stream).text();
    }
    return await response.text();
  }

  async function fetchLexiconText(langCode) {
    const langEntry = catalog?.languages?.find((l) => l.code === langCode);
    const bundled = langEntry?.lexiconFile;
    const candidates = [];
    if (bundled) candidates.push({ url: `lexicons/bundled/${bundled}` });
    const manifestEntry = manifestPacks.get(langCode);
    if (manifestEntry) {
      candidates.push({ url: `lexicons/${manifestEntry.id}.txt.gz` });
      if (manifestEntry.url) candidates.push({ url: manifestEntry.url });
    }
    candidates.push({ url: `lexicons/${langCode}-open.txt.gz` });

    let lastErr = null;
    for (const candidate of candidates) {
      try {
        const res = await fetch(candidate.url);
        if (!res.ok) continue;
        const buf = await res.arrayBuffer();
        const bytes = new Uint8Array(buf);
        const isGzipMagic = bytes.length >= 2 && bytes[0] === 0x1f && bytes[1] === 0x8b;
        if (isGzipMagic) return await decompressGzip(new Response(buf));
        return new TextDecoder('utf-8').decode(bytes);
      } catch (err) {
        lastErr = err;
      }
    }
    throw lastErr || new Error(`Dictionary pack for "${langCode}" could not be loaded.`);
  }

  async function ensureLanguageLoaded(langCode) {
    if (loadedLanguages.has(langCode)) return;
    const startEpoch = languageLoadEpoch.get(langCode) || 0;
    const langInfo = catalog?.languages?.find((l) => l.code === langCode);
    const displayName = langInfo ? langInfo.displayName : langCode.toUpperCase();
    const rawText = await fetchLexiconText(langCode);
    if ((languageLoadEpoch.get(langCode) || 0) !== startEpoch || loadedLanguages.has(langCode)) {
      return;
    }
    const result = callJson(wasm.loadLexicon, langCode, displayName, rawText);
    if (!result.ok) {
      throw new Error(result.error || `Failed to parse dictionary for ${langCode}`);
    }
    loadedLanguages.add(result.languageCode);
  }

  // The next match reloads the real dictionary for any language a custom word list replaced.
  function forgetCustomDictionaries() {
    for (const code of customDictLanguages) {
      languageLoadEpoch.set(code, (languageLoadEpoch.get(code) || 0) + 1);
      loadedLanguages.delete(code);
    }
    customDictLanguages.clear();
  }

  async function loadManifestCatalog() {
    try {
      const res = await fetch('lexicons/manifest.json');
      if (!res.ok) return;
      const data = await res.json();
      if (Array.isArray(data.packs)) {
        for (const pack of data.packs) {
          if (pack.languageCode) manifestPacks.set(pack.languageCode, pack);
        }
      }
      const count = manifestPacks.size || (catalog?.languages?.length || 16);
      const statusEl = el('home-lang-status');
      if (statusEl) statusEl.textContent = `${count} bundled dictionaries ready for offline browser play.`;
      const toolsSub = el('tools-dict-sub');
      if (toolsSub) toolsSub.textContent = `${count} bundled languages + custom word lists`;
    } catch {}
  }

  function localSeatIndex() {
    if (mp && mp.isActive() && mp.status === 'IN_MATCH') {
      return mp.mySeatIndex;
    }
    return matchState?.visibleRackSeat ?? 0;
  }

  // Guests only receive state from the host: their own engine holds no match, or an older one.
  function isMultiplayerGuest() {
    return matchIsHosted || Boolean(mp && mp.isGuest());
  }

  function isLiveMultiplayerGuest() {
    return Boolean(mp && mp.isGuest() && mp.status === 'IN_MATCH');
  }

  // The match on screen belongs to the room, which is still open. A new solo game would leave it.
  function isRoomMatch() {
    return matchIsFromRoom && Boolean(mp && mp.isActive());
  }

  function hasLostHostedMatch() {
    return matchIsHosted && !isLiveMultiplayerGuest();
  }

  function isLiveMultiplayerHost() {
    return Boolean(mp && mp.isHost() && mp.status === 'IN_MATCH');
  }

  function stopTicker() {
    if (tickerHandle !== null) {
      clearInterval(tickerHandle);
      tickerHandle = null;
      tickerIntervalMs = 0;
    }
  }

  // A room's clocks and computer players run in the host's page, for everyone, wherever the host has gone.
  // A game against the computer waits while its board is off the screen.
  function isClockPaused() {
    return !matchState || matchState.status !== 'IN_PROGRESS' || isMultiplayerGuest() ||
      (activeScreen !== 'match' && !isLiveMultiplayerHost());
  }

  /** The engine takes at most this much time in one tick. */
  const MAX_TICK_MS = 5000;
  /** A browser wakes a page in the background as rarely as once a minute. A longer gap means the device slept. */
  const MAX_CATCH_UP_MS = 65000;
  let lastRoomTickAt = 0;

  /** Runs a room's clocks by the time that really passed, as a page in the background gets far fewer timer calls. */
  function tickRoom(tickMs) {
    const now = Date.now();
    lastRoomTickAt = Math.min(now, Math.max(lastRoomTickAt, now - MAX_CATCH_UP_MS));
    let last = { ok: false };
    let changed = false;
    while (now - lastRoomTickAt >= tickMs) {
      const deltaMs = now - lastRoomTickAt >= MAX_TICK_MS ? MAX_TICK_MS : tickMs;
      lastRoomTickAt += deltaMs;
      const res = callJson(wasm.tickSession, deltaMs);
      if (!res.ok || !res.state) return res;
      journalTick(deltaMs, res);
      changed = changed || res.changed;
      last = { ...res, changed };
      if (res.state.status !== 'IN_PROGRESS' || res.state.activeIsAi) {
        lastRoomTickAt = now;
        break;
      }
    }
    return last;
  }

  function ensureTickerRunning() {
    if (isClockPaused()) {
      stopTicker();
      return;
    }
    let desiredMs = 0;
    if (matchState.modeFamily === 'FREE_FOR_ALL') {
      desiredMs = 300;
    } else if (matchState.modeFamily === 'SPEED_BLITZ' && !matchState.speedBlitz?.isPaused) {
      desiredMs = 250;
    } else if (matchState.modeFamily === 'ITEM_MODE' && matchState.itemMode?.isFrenzyActive) {
      desiredMs = 300;
    } else if (matchState.modeFamily === 'GROWING_BOARD' && matchState.growing?.hardModeDecay) {
      desiredMs = 1000;
    } else if ((matchState.modeFamily === 'STANDARD' || matchState.modeFamily === 'DAILY_MATCH') && matchState.matchClock && matchState.matchClock.mode !== 'NONE') {
      desiredMs = 500;
    }

    if (desiredMs === 0) {
      stopTicker();
      return;
    }
    if (tickerHandle !== null && tickerIntervalMs === desiredMs) return;
    stopTicker();
    tickerIntervalMs = desiredMs;
    lastRoomTickAt = Date.now();
    tickerHandle = setInterval(() => {
      if (isClockPaused()) {
        stopTicker();
        return;
      }
      const isRoom = isLiveMultiplayerHost();
      const res = isRoom ? tickRoom(desiredMs) : callJson(wasm.tickSession, desiredMs);
      if (res.ok && res.state) {
        if (!isRoom) journalTick(desiredMs, res);
        const hadBoardChange = res.changed;
        if (isRoom) {
          if (hadBoardChange) {
            mp.broadcastAllSeatStates();
          }
        } else {
          const prevState = matchState;
          const growingBoardChanged =
            res.state.modeFamily === 'GROWING_BOARD' && (
              !prevState ||
              prevState.status !== res.state.status ||
              prevState.board?.width !== res.state.board?.width ||
              (prevState.board?.tiles?.length || 0) !== (res.state.board?.tiles?.length || 0) ||
              (prevState.board?.bonuses?.length || 0) !== (res.state.board?.bonuses?.length || 0) ||
              (prevState.board?.startZone?.length || 0) !== (res.state.board?.startZone?.length || 0) ||
              (prevState.growing?.decayRingsLost || 0) !== (res.state.growing?.decayRingsLost || 0) ||
              (prevState.growing?.decayedCenterRadius || 0) !== (res.state.growing?.decayedCenterRadius || 0) ||
              (prevState.growing?.dangerRingCoords?.length || 0) !== (res.state.growing?.dangerRingCoords?.length || 0)
            );
          const standardTurnOrStatusChanged =
            (res.state.modeFamily === 'STANDARD' || res.state.modeFamily === 'DAILY_MATCH') && (
              !prevState ||
              prevState.status !== res.state.status ||
              prevState.turnNumber !== res.state.turnNumber ||
              prevState.activeSeatIndex !== res.state.activeSeatIndex
            );
          const nextState = keepBlankExchanges(res.state);
          // Prune any draft tile whose square was taken or decayed away
          if ((hadBoardChange || growingBoardChanged) && draftPlacements.length) {
            const occupied = new Set((nextState.board?.tiles || []).map((t) => `${t.x},${t.y}`));
            const blocked = new Set((nextState.board?.bonuses || []).filter((b) => b.type === 'BLOCKED').map((b) => `${b.x},${b.y}`));
            const validIds = new Set((nextState.rack || []).map((t) => t.id));
            draftPlacements = draftPlacements.filter((d) => !occupied.has(`${d.x},${d.y}`) && !blocked.has(`${d.x},${d.y}`) && validIds.has(d.tileId));
          }
          matchState = nextState;
          if (matchState.modeFamily === 'SPEED_BLITZ') {
            renderModeHud();
            if (matchState.status === 'FINISHED') {
              renderAll();
              stopTicker();
            }
          } else if (matchState.modeFamily === 'GROWING_BOARD') {
            if (growingBoardChanged || matchState.status === 'FINISHED') {
              renderAll();
            } else {
              renderModeHud();
            }
            if (matchState.status === 'FINISHED') {
              stopTicker();
            }
          } else if (matchState.modeFamily === 'STANDARD' || matchState.modeFamily === 'DAILY_MATCH') {
            if (standardTurnOrStatusChanged) {
              clearDraft();
              peelSelectedCoords = [];
              selectedRackTileId = null;
              cursor = null;
              swapMode = false;
              giftMode = false;
              swapSelectedIds.clear();
              renderAll();
              if (matchState.status === 'FINISHED') {
                stopTicker();
              } else {
                maybePromptHandoff(prevState?.activeSeatIndex);
                maybeRunAiTurn();
              }
            } else if (hadBoardChange) {
              renderModeHud();
              renderScoreboard();
            }
          } else if (hadBoardChange) {
            renderAll();
          }
        }
      }
    }, desiredMs);
  }

  function populateSelectOptions(sel, items, valueKey, labelFn, defaultValue) {
    if (!sel || !Array.isArray(items)) return;
    sel.textContent = '';
    for (const item of items) {
      const opt = document.createElement('option');
      opt.value = item[valueKey];
      opt.textContent = labelFn(item);
      if (defaultValue !== undefined && opt.value === String(defaultValue)) {
        opt.selected = true;
      }
      sel.appendChild(opt);
    }
    if (defaultValue !== undefined && items.some((item) => String(item[valueKey]) === String(defaultValue))) {
      sel.value = String(defaultValue);
    } else if (items.length) {
      sel.value = String(items[0][valueKey]);
    }
  }

  function populateSetupForm() {
    if (catalog.modeCategories?.length) {
      hubCategory = catalog.modeCategories[0].id;
    }
    if (catalog.defaultModeId) {
      hubSelectedMode = catalog.defaultModeId;
      lastMatchConfig.gameMode = catalog.defaultModeId;
    }

    // Sync multiplayer supported modes directly from core GameCatalog
    const mpModes = (catalog.modes || []).filter((m) => m.supportsMultiplayer);
    if (window.CwMultiplayerManager?.setMultiplayerModes && mpModes.length) {
      window.CwMultiplayerManager.setMultiplayerModes(mpModes.map((m) => m.id));
    }

    // Mode Hub category tabs
    const tabsEl = el('mode-tabs');
    if (tabsEl && Array.isArray(catalog.modeCategories)) {
      tabsEl.textContent = '';
      for (const cat of catalog.modeCategories) {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = cat.id === hubCategory ? 'mode-tab active' : 'mode-tab';
        btn.dataset.cat = cat.id;
        btn.setAttribute('role', 'tab');
        btn.textContent = cat.title;
        btn.addEventListener('click', () => {
          hubCategory = cat.id;
          tabsEl.querySelectorAll('.mode-tab').forEach((t) => t.classList.toggle('active', t === btn));
          const first = (catalog.modes || []).find((m) => m.categoryId === hubCategory);
          if (first) hubSelectedMode = first.id;
          renderModeCards();
          updateSetupFieldVisibility();
        });
        tabsEl.appendChild(btn);
      }
    }

    // Multiplayer mode dropdowns (In-Development modes hidden until expanded)
    refreshMultiplayerModeSelects(catalog.defaultModeId || 'STANDARD', catalog.defaultModeId || 'STANDARD');

    // Quick reactions bar in live multiplayer panel
    const reactBar = el('mp-reaction-bar');
    if (reactBar && Array.isArray(catalog.quickReactions)) {
      const copyBtn = el('btn-mp-copy-inline');
      reactBar.textContent = '';
      for (const qr of catalog.quickReactions) {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'btn btn-ghost btn-sm react-btn';
        btn.title = qr.label;
        btn.setAttribute('aria-label', qr.label);
        btn.textContent = qr.emoji;
        btn.addEventListener('click', () => mp?.sendReaction(qr.emoji, qr.label));
        reactBar.appendChild(btn);
      }
      if (copyBtn) reactBar.appendChild(copyBtn);
    }

    syncPresetSelectors();

    const langTargets = [el('cfg-language'), el('mp-host-language'), el('home-language-select')];
    for (const sel of langTargets) {
      populateSelectOptions(sel, catalog.languages, 'code', (l) => l.displayName, lastMatchConfig.language || 'en');
    }

    populateSelectOptions(el('cfg-ai-style'), catalog.aiStyles, 'id', (s) => s.label, 'BALANCED');
    populateSelectOptions(el('cfg-board-size'), catalog.boardSizes, 'id', (b) => b.label, '11');
    populateSelectOptions(el('cfg-gridlock-size'), catalog.gridlockSizes, 'id', (g) => g.label, 'GRIDLOCK_MEDIUM');
    populateSelectOptions(el('cfg-practice-sub'), catalog.practiceSubModes, 'id', (s) => s.label, 'RACK');
    populateSelectOptions(
      el('cfg-theme-category'),
      catalog.themeCategories,
      'id',
      (tc) => `${tc.name} (${tc.wordCount} words)`,
      'FOODS'
    );

    // Populate Item Vault preview list (all 29 items from core catalog)
    const vaultList = el('cfg-item-vault-list');
    if (vaultList && Array.isArray(catalog.items)) {
      vaultList.textContent = '';
      for (const item of catalog.items) {
        const row = document.createElement('div');
        row.className = 'item-vault-row';
        const title = document.createElement('strong');
        title.textContent = item.name || item.type;
        const desc = document.createElement('span');
        desc.className = 'muted-label';
        desc.textContent = item.description || '';
        row.appendChild(title);
        row.appendChild(desc);
        vaultList.appendChild(row);
      }
    }

    const milestonesStrip = el('cfg-growing-milestones-strip');
    if (milestonesStrip) {
      milestonesStrip.textContent = '5×5 → 7×7 → 9×9 → 11×11 → 15×15 → 21×21 → 31×31 → 51×51';
    }

    const sortModes = catalogSortModes();
    if (el('btn-sort') && sortModes.length) {
      el('btn-sort').textContent = sortModes[0].label;
    }

    renderModeCards();
    updateSetupFieldVisibility();
    updateAiDifficultyPreview(Number(el('cfg-ai-level').value));
    renderHomeScreen();
  }

  function updateCustomThemeWordCount() {
    const out = el('cfg-custom-theme-count');
    const raw = el('cfg-custom-theme-words')?.value || '';
    const unique = new Set(
      raw.split(/[\s,;]+/)
        .map((w) => w.trim().toUpperCase())
        .filter((w) => w.length >= 2)
    );
    if (out) {
      out.textContent = unique.size >= 15
        ? `${unique.size} unique custom words ready`
        : `${unique.size} / 15 words`;
    }
  }

  function syncGrowingAiCountOptions() {
    const sel = el('cfg-growing-ai-count');
    if (!sel) return;
    const totalPlayers = Math.max(2, Math.min(4, Number(el('cfg-players')?.value) || 2));
    const maxBots = totalPlayers - 1;
    const prevRaw = sel.value;
    const prevNum = prevRaw === '' ? 1 : Number(prevRaw);
    const clamped = Number.isNaN(prevNum) ? 1 : Math.max(0, Math.min(maxBots, prevNum));
    const opts = [];
    for (let i = 0; i <= maxBots; i++) {
      opts.push({ id: String(i), label: i === 0 ? '0 AI Bots (All Human)' : (i === 1 ? '1 AI Bot' : `${i} AI Bots`) });
    }
    populateSelectOptions(sel, opts, 'id', (o) => o.label, String(clamped));
    sel.value = String(clamped);
  }

  function isSeatMixableMode(modeId) {
    const norm = normalizeModeId(modeId);
    const meta = catalogMode(norm);
    if (meta?.isSoloOnly) return false;
    return norm !== 'FREE_FOR_ALL' && norm !== 'FFA_GROWING' && norm !== 'GROWING_COOPERATIVE';
  }

  function applyModeSelectionToSeatKinds(modeVal, totalPlayers) {
    const count = Math.max(2, Math.min(4, Number(totalPlayers) || 2));
    cfgSeatKinds[0] = 'HUMAN';
    if (modeVal === 'PASS_AND_PLAY') {
      for (let i = 1; i < 4; i++) cfgSeatKinds[i] = 'HUMAN';
    } else if (modeVal === 'SOLO_AI') {
      for (let i = 1; i < 4; i++) cfgSeatKinds[i] = 'AI';
    } else if (modeVal === 'MIXED') {
      const active = cfgSeatKinds.slice(1, count);
      const hasHuman = active.includes('HUMAN');
      const hasAi = active.includes('AI');
      if (count >= 3 && (!hasHuman || !hasAi)) {
        cfgSeatKinds[1] = 'HUMAN';
        for (let i = 2; i < 4; i++) cfgSeatKinds[i] = 'AI';
      } else if (count === 2 && !hasAi) {
        cfgSeatKinds[1] = 'AI';
      }
    }
  }

  function syncSeatKindsFromGrowingAiCount() {
    const totalPlayers = Math.max(2, Math.min(4, Number(el('cfg-players')?.value) || 2));
    const bots = Math.max(0, Math.min(totalPlayers - 1, Number(el('cfg-growing-ai-count')?.value) || 0));
    const humans = totalPlayers - bots;
    for (let i = 0; i < 4; i++) {
      cfgSeatKinds[i] = i < humans ? 'HUMAN' : 'AI';
    }
  }

  function renderSetupSeatRoster(totalPlayers, { isGrowingComp = false, isItemMode = false } = {}) {
    const list = el('cfg-seat-roster-list');
    const summaryEl = el('cfg-seat-roster-summary');
    if (!list) return;
    const count = Math.max(2, Math.min(4, Number(totalPlayers) || 2));
    cfgSeatKinds[0] = 'HUMAN';
    let humanCount = 1;
    let aiCount = 0;
    for (let i = 1; i < count; i++) {
      if (cfgSeatKinds[i] === 'HUMAN') humanCount++;
      else {
        cfgSeatKinds[i] = 'AI';
        aiCount++;
      }
    }
    if (summaryEl) {
      const hLbl = humanCount === 1 ? '1 Human' : `${humanCount} Humans`;
      const aLbl = aiCount === 0 ? '0 AI' : (aiCount === 1 ? '1 AI' : `${aiCount} AI`);
      summaryEl.textContent = `${hLbl} · ${aLbl}`;
    }

    list.textContent = '';
    const hostName = el('cfg-player-name')?.value?.trim() || 'You';
    for (let i = 0; i < count; i++) {
      const row = document.createElement('div');
      row.className = 'seat-roster-row';

      const lbl = document.createElement('span');
      lbl.className = 'seat-roster-label';
      lbl.textContent = i === 0 ? `Seat 1 · ${hostName}` : `Seat ${i + 1}`;
      row.appendChild(lbl);

      if (i === 0) {
        const hostBadge = document.createElement('span');
        hostBadge.className = 'pill';
        hostBadge.textContent = 'Human (Host)';
        row.appendChild(hostBadge);
      } else {
        const toggleWrap = document.createElement('div');
        toggleWrap.className = 'seat-kind-toggle';
        toggleWrap.setAttribute('role', 'group');
        toggleWrap.setAttribute('aria-label', `Seat ${i + 1} player type`);

        for (const [kind, label] of [['HUMAN', 'Human'], ['AI', 'AI Bot']]) {
          const btn = document.createElement('button');
          btn.type = 'button';
          const isAct = cfgSeatKinds[i] === kind;
          btn.className = `seat-kind-btn${isAct ? ' active' : ''}`;
          btn.dataset.seatIndex = String(i);
          btn.dataset.seatKind = kind;
          btn.setAttribute('aria-pressed', isAct ? 'true' : 'false');
          btn.textContent = label;
          btn.addEventListener('click', () => {
            cfgSeatKinds[i] = kind;
            const nextActive = cfgSeatKinds.slice(1, count);
            const nextAiCount = nextActive.filter((k) => k === 'AI').length;
            if (isGrowingComp && el('cfg-growing-ai-count')) {
              el('cfg-growing-ai-count').value = String(nextAiCount);
            } else if (!isItemMode && el('cfg-mode')) {
              if (nextAiCount === 0) el('cfg-mode').value = 'PASS_AND_PLAY';
              else if (nextAiCount === count - 1) el('cfg-mode').value = 'SOLO_AI';
              else el('cfg-mode').value = 'MIXED';
            }
            updateSetupFieldVisibility();
          });
          toggleWrap.appendChild(btn);
        }
        row.appendChild(toggleWrap);
      }
      list.appendChild(row);
    }
  }

  function buildConfiguredSeats(totalPlayers, playerName, aiLevel, aiStyle) {
    const count = Math.max(2, Math.min(4, Number(totalPlayers) || 2));
    const profileName = catalog?.aiLevels?.find((p) => p.level === aiLevel)?.name || `Lv.${aiLevel}`;
    const totalBots = cfgSeatKinds.slice(1, count).filter((k) => k === 'AI').length;
    let botNum = 0;
    let humanNum = 0;
    const seats = [];
    for (let i = 0; i < count; i++) {
      const kind = i === 0 ? 'HUMAN' : (cfgSeatKinds[i] === 'HUMAN' ? 'HUMAN' : 'AI');
      if (kind === 'HUMAN') {
        humanNum++;
        seats.push({
          playerId: `human-${i}`,
          displayName: i === 0 ? (playerName || 'You') : `Player ${humanNum}`,
          kind: 'HUMAN'
        });
      } else {
        botNum++;
        const suffix = totalBots > 1 ? ` #${botNum}` : '';
        seats.push({
          playerId: `ai-${i}`,
          displayName: `AI ${profileName}${suffix}`,
          kind: 'AI',
          aiTier: aiLevel,
          aiStyle
        });
      }
    }
    return seats;
  }

  function clearPendingCustomDict() {
    pendingCustomDictFile = null;
    const input = el('cfg-custom-dict');
    if (input) input.value = '';
  }

  function syncCfgShiftyUi() {
    document.querySelectorAll('[data-cfg-shifty-interval]').forEach((btn) => {
      const isAct = Number(btn.dataset.cfgShiftyInterval) === cfgShiftyInterval;
      btn.classList.toggle('active', isAct);
      btn.setAttribute('aria-pressed', isAct ? 'true' : 'false');
    });
    const ringsChecked = Boolean(el('cfg-shifty-rings')?.checked);
    el('cfg-shifty-ring-placement')?.classList.toggle('hidden', !ringsChecked);
    document.querySelectorAll('[data-cfg-ring-center]').forEach((btn) => {
      const isAct = (btn.dataset.cfgRingCenter === 'true') === cfgShiftyRingCenterOnly;
      btn.classList.toggle('active', isAct);
      btn.setAttribute('aria-pressed', isAct ? 'true' : 'false');
    });
    const warnEl = el('cfg-shifty-balance-warn');
    if (warnEl) {
      const modeVal = el('cfg-mode')?.value || 'SOLO_AI';
      const pCount = modeVal === 'SOLO_SOLITAIRE' ? 1 : (Number(el('cfg-players')?.value) || 2);
      const unbalanced = pCount >= 2 && cfgShiftyInterval % pCount === 0;
      warnEl.classList.toggle('hidden', !unbalanced);
    }
  }

  function syncBoardSizeOptionsForMode(modeId) {
    const sel = el('cfg-board-size');
    const lbl = el('cfg-board-size-label');
    if (!sel) return;
    if (modeId === 'FREE_FOR_ALL' || modeId === 'FFA_GROWING') {
      const ffaChoices = [
        { id: '11', label: 'Blitz 11×11 (Default)' },
        { id: '15', label: 'Standard 15×15' },
        { id: 'GROWING', label: 'Growing Board (5×5 → 51×51)' }
      ];
      const targetVal = modeId === 'FFA_GROWING'
        ? 'GROWING'
        : (['11', '15', 'GROWING'].includes(String(sel.value)) ? String(sel.value) : '11');
      populateSelectOptions(sel, ffaChoices, 'id', (o) => o.label, targetVal);
      if (lbl) lbl.textContent = 'Board Format';
    } else {
      const itemSizes = (catalog?.boardSizes || [
        { id: '9', label: '9×9 Quick' },
        { id: '11', label: '11×11 Medium' },
        { id: '15', label: '15×15 Standard' }
      ]);
      const fallback = itemSizes.some((o) => String(o.id) === String(sel.value)) ? String(sel.value) : '11';
      populateSelectOptions(sel, itemSizes, 'id', (o) => o.label, fallback);
      if (lbl) lbl.textContent = 'Board Size';
    }
  }

  function openSetupModalForMode(modeId, presetId = null, { focused = false } = {}) {
    clearPendingCustomDict();
    const isLegacyShifty = presetId === 'SHIFTY_BOARD';
    const targetMode = normalizeModeId(isLegacyShifty ? 'SHIFTY' : (modeId || 'STANDARD'));
    const effectivePreset = isLegacyShifty ? null : presetId;
    const meta = catalogMode(targetMode);
    setupFocusMode = focused ? (meta?.id || targetMode) : null;
    if (meta?.categoryId) {
      hubCategory = meta.categoryId;
      const tabsEl = el('mode-tabs');
      if (tabsEl) {
        tabsEl.querySelectorAll('.mode-tab').forEach((t) => t.classList.toggle('active', t.dataset.cat === hubCategory));
      }
    }
    hubSelectedMode = meta?.id || targetMode;
    if (effectivePreset && el('cfg-preset')) {
      el('cfg-preset').value = effectivePreset;
    }
    if (el('cfg-language')) el('cfg-language').value = lastMatchConfig.language || 'en';
    if (hubSelectedMode === 'ITEM_MODE') {
      applyModeSelectionToSeatKinds('SOLO_AI', el('cfg-players')?.value || 2);
    } else if (hubSelectedMode === 'GROWING_COMPETITIVE') {
      syncGrowingAiCountOptions();
      syncSeatKindsFromGrowingAiCount();
    } else if (isSeatMixableMode(hubSelectedMode)) {
      applyModeSelectionToSeatKinds(el('cfg-mode')?.value || 'SOLO_AI', el('cfg-players')?.value || 2);
    }
    if (el('cfg-ai-level')) {
      el('cfg-ai-level').value = String(lastMatchConfig.aiLevel || 5);
      updateAiDifficultyPreview(Number(el('cfg-ai-level').value));
    }
    if (el('cfg-coop-target')) {
      el('cfg-coop-target').value = String([250, 350, 500].includes(Number(lastMatchConfig.coopTarget)) ? lastMatchConfig.coopTarget : 350);
    }
    if (el('cfg-theme-rack')) {
      el('cfg-theme-rack').value = String([9, 10, 11].includes(Number(lastMatchConfig.themeRackSize)) ? lastMatchConfig.themeRackSize : 10);
    }
    if (el('cfg-growing-show-all-racks')) {
      el('cfg-growing-show-all-racks').checked = Boolean(lastMatchConfig.showAllRacks);
    }
    if (el('cfg-shifty-size')) {
      el('cfg-shifty-size').value = String([9, 11, 15].includes(Number(lastShiftySetup.boardSize)) ? lastShiftySetup.boardSize : 11);
    }
    cfgShiftyInterval = [2, 3, 4, 5, 6].includes(Number(lastShiftySetup.intervalTurns)) ? Number(lastShiftySetup.intervalTurns) : 3;
    cfgShiftyRingCenterOnly = Boolean(lastShiftySetup.ringCenterOnly);
    if (el('cfg-shifty-lines')) el('cfg-shifty-lines').checked = lastShiftySetup.lineShiftsEnabled !== false;
    if (el('cfg-shifty-rings')) el('cfg-shifty-rings').checked = Boolean(lastShiftySetup.ringRotationEnabled);

    const titleEl = el('new-match-title');
    if (titleEl) {
      if (setupFocusMode === 'SHIFTY') {
        titleEl.textContent = 'Shifty Mode Setup';
      } else if (setupFocusMode && setupFocusMode.startsWith('GROWING_')) {
        titleEl.textContent = 'Growing Board Setup';
      } else if (setupFocusMode && meta?.title) {
        titleEl.textContent = `${meta.title} Setup`;
      } else {
        titleEl.textContent = 'Game Modes & Match Setup';
      }
    }
    el('mode-tabs')?.classList.toggle('hidden', Boolean(setupFocusMode));

    renderModeCards();
    updateSetupFieldVisibility();
    openModal('modal-new-match');
  }

  /** The Continue card on Home: the live game in memory, or the one saved before a reload. */
  /** Offers the room this browser hosted when its tab was closed, or its connection never came back. */
  function renderHostedRoomCard() {
    const card = el('home-room-card');
    if (!card) return;
    const saved = mp?.isActive() ? null : loadHostedRoom();
    card.classList.toggle('hidden', !saved);
    if (!saved) return;
    el('home-room-title').textContent = `Your room ${saved.room.roomCode}`;
    const players = saved.room.humanPeers.filter((p) => !p.isHost).map((p) => p.displayName);
    el('home-room-sub').textContent = players.length ? `With ${players.join(', ')}` : 'Nobody had joined yet';
  }

  function renderResumeCard() {
    renderHostedRoomCard();
    const resumeSec = el('home-resume-section');
    const discardBtn = el('btn-home-resume-discard');
    if (resumeSec) {
      if (matchState && !shouldOfferSavedMatch()) {
        resumeSec.classList.remove('hidden');
        if (discardBtn) discardBtn.classList.add('hidden');
        const isDone = matchState.status === 'FINISHED';
        const badgeEl = el('home-resume-badge');
        if (badgeEl) {
          badgeEl.textContent = isDone ? 'Finished' : (canHumanAct() ? 'Your Turn' : 'In Progress');
        }
        const turnEl = el('home-resume-turn');
        if (turnEl) turnEl.textContent = `Turn ${matchState.turnNumber || 1}`;
        const titleEl = el('home-resume-title');
        if (titleEl) titleEl.textContent = matchState.rulesetName || 'Active Match';
        const scoresEl = el('home-resume-scores');
        if (scoresEl) {
          scoresEl.textContent = (matchState.seats || [])
            .map((s) => `${s.displayName}: ${s.score}`)
            .join(' • ');
        }
      } else if (savedActiveMatch?.summary) {
        resumeSec.classList.remove('hidden');
        if (discardBtn) discardBtn.classList.remove('hidden');
        const sum = savedActiveMatch.summary;
        const badgeEl = el('home-resume-badge');
        if (badgeEl) badgeEl.textContent = 'Saved Game';
        const turnEl = el('home-resume-turn');
        if (turnEl) turnEl.textContent = `Turn ${sum.turnNumber || 1}`;
        const titleEl = el('home-resume-title');
        if (titleEl) titleEl.textContent = sum.title || 'Saved Match';
        const scoresEl = el('home-resume-scores');
        if (scoresEl) scoresEl.textContent = savedMatchError || sum.scoresText || '';
      } else {
        resumeSec.classList.add('hidden');
        if (discardBtn) discardBtn.classList.add('hidden');
      }
    }
  }

  function renderHomeScreen() {
    if (!catalog) return;

    // 1. In-Progress Game Resume Card
    renderResumeCard();

    // 2. Hero Quick-Play Card (ruleset, 4-band AI skill bar, summary line)
    const activePreset = findRulesetById(lastMatchConfig.preset);
    const activeLang = (catalog.languages || []).find((l) => l.code === lastMatchConfig.language) || catalog.languages?.[0];
    const aiLevel = Number(lastMatchConfig.aiLevel) || 5;
    const band = aiBandForLevel(aiLevel);
    const aiProfile = (catalog.aiLevels || []).find((p) => p.level === aiLevel);

    if (el('home-hero-welcome')) el('home-hero-welcome').textContent = hasPlayedBefore() ? 'WELCOME BACK' : 'WELCOME';
    const heroRuleset = el('home-hero-ruleset');
    if (heroRuleset) heroRuleset.textContent = activePreset?.name || 'Standard';

    const ctaLabel = el('quick-play-cta-label');
    if (ctaLabel) ctaLabel.textContent = `Start game vs Computer (${band.label})`;

    const dims = activePreset ? `${activePreset.width || 15}×${activePreset.height || 15}` : '15×15';
    const summaryText = `${activePreset?.name || 'Standard'} (${dims}) • ${activeLang?.displayName || 'English'} • Level ${aiLevel}`;
    const qpSummary = el('quick-play-summary');
    if (qpSummary) qpSummary.textContent = summaryText;
    const newGameSummary = el('home-new-game-summary');
    if (newGameSummary) newGameSummary.textContent = `vs Computer (${band.label}) • ${summaryText}`;
    const rulesSummary = el('home-rulesets-summary');
    if (rulesSummary) rulesSummary.textContent = `Active: ${activePreset?.name || 'Standard'}`;

    const skillHeading = el('home-skill-heading');
    if (skillHeading) {
      skillHeading.textContent = `Computer Skill: ${aiProfile?.label || `Level ${aiLevel}`}`;
    }
    const skillSummary = el('home-skill-summary');
    if (skillSummary) {
      skillSummary.textContent = aiProfile?.summary || '';
    }
    document.querySelectorAll('#home-skill-segmented .m3-seg-btn').forEach((btn) => {
      const isActive = btn.dataset.aiBand === band.id;
      btn.classList.toggle('active', isActive);
      btn.setAttribute('aria-pressed', isActive ? 'true' : 'false');
    });

    // 3. Unified Game Rules Section (Android RulesetsSection)
    const rulesetList = el('home-rulesets-list');
    const toggleBtn = el('btn-home-rulesets-toggle');
    if (rulesetList) rulesetList.textContent = '';

    if (rulesetList) {
      const allRules = allAvailableRulesets();
      const sortedRules = [...allRules].sort((a, b) => {
        const aActive = a.id === lastMatchConfig.preset ? 0 : 1;
        const bActive = b.id === lastMatchConfig.preset ? 0 : 1;
        if (aActive !== bActive) return aActive - bActive;
        const aPin = pinnedRulesetIds.has(a.id) ? 0 : 1;
        const bPin = pinnedRulesetIds.has(b.id) ? 0 : 1;
        if (aPin !== bPin) return aPin - bPin;
        const aCust = a.isCustom ? 0 : 1;
        const bCust = b.isCustom ? 0 : 1;
        if (aCust !== bCust) return aCust - bCust;
        return 0;
      });
      const pinnedCount = sortedRules.filter((r) => pinnedRulesetIds.has(r.id)).length;
      const collapsedLimit = Math.max(3, 1 + pinnedCount);
      const visibleRules = showAllRulesets ? sortedRules : sortedRules.slice(0, collapsedLimit);

      for (const rule of visibleRules) {
        const isSelected = rule.id === lastMatchConfig.preset;
        const isPinned = pinnedRulesetIds.has(rule.id);
        const specText = formatRulesetSpec(rule);

        const card = document.createElement('div');
        card.className = isSelected ? 'ruleset-card active' : 'ruleset-card';
        card.dataset.rulesetId = rule.id;

        const mainBtn = document.createElement('button');
        mainBtn.type = 'button';
        mainBtn.className = 'ruleset-card-main';
        mainBtn.dataset.selectRuleset = rule.id;

        const copy = document.createElement('div');
        copy.className = 'ruleset-card-copy';
        const tRow = document.createElement('div');
        tRow.className = 'ruleset-card-title-row';
        if (isSelected) {
          const chk = document.createElement('span');
          chk.className = 'preset-strip-check';
          chk.textContent = '✓';
          tRow.appendChild(chk);
        }
        const nm = document.createElement('span');
        nm.className = 'ruleset-card-name';
        nm.textContent = rule.name;
        tRow.appendChild(nm);
        if (isPinned) {
          const pinPill = document.createElement('span');
          pinPill.className = 'pill pill-pinned';
          pinPill.textContent = 'Pinned';
          tRow.appendChild(pinPill);
        }
        if (rule.id === 'STANDARD') {
          const pill = document.createElement('span');
          pill.className = 'pill pill-ruleset';
          pill.textContent = 'Standard';
          tRow.appendChild(pill);
        } else if (rule.isCustom) {
          const pill = document.createElement('span');
          pill.className = 'pill pill-custom';
          pill.textContent = 'Custom';
          tRow.appendChild(pill);
        }
        const sp = document.createElement('div');
        sp.className = 'ruleset-card-spec';
        sp.textContent = specText;
        copy.appendChild(tRow);
        copy.appendChild(sp);
        mainBtn.appendChild(copy);
        mainBtn.addEventListener('click', () => {
          lastMatchConfig.preset = rule.id;
          if (el('cfg-preset')) el('cfg-preset').value = rule.id;
          if (el('mp-host-preset')) el('mp-host-preset').value = rule.id;
          renderHomeScreen();
        });

        const actions = document.createElement('div');
        actions.className = 'ruleset-card-actions';

        const pinBtn = document.createElement('button');
        pinBtn.type = 'button';
        pinBtn.className = isPinned ? 'ruleset-icon-btn pinned' : 'ruleset-icon-btn';
        pinBtn.dataset.pinRuleset = rule.id;
        pinBtn.title = isPinned ? 'Unpin ruleset' : 'Pin ruleset';
        pinBtn.setAttribute('aria-label', `${isPinned ? 'Unpin' : 'Pin'} ${rule.name}`);
        pinBtn.setAttribute('aria-pressed', isPinned ? 'true' : 'false');
        pinBtn.textContent = '📌';
        pinBtn.addEventListener('click', (ev) => {
          ev.stopPropagation();
          if (pinnedRulesetIds.has(rule.id)) pinnedRulesetIds.delete(rule.id);
          else pinnedRulesetIds.add(rule.id);
          savePinnedRulesets();
          renderHomeScreen();
        });
        actions.appendChild(pinBtn);

        const editBtn = document.createElement('button');
        editBtn.type = 'button';
        editBtn.className = 'ruleset-icon-btn';
        editBtn.dataset.editRuleset = rule.id;
        editBtn.title = rule.isCustom ? 'Edit ruleset & custom board' : 'Copy & customize ruleset';
        editBtn.setAttribute('aria-label', `${rule.isCustom ? 'Edit' : 'Copy and customize'} ${rule.name}`);
        editBtn.textContent = rule.isCustom ? '✎' : '⧉';
        editBtn.addEventListener('click', (ev) => {
          ev.stopPropagation();
          openRulesetEditor(rule, { copyAsNew: !rule.isCustom });
        });
        actions.appendChild(editBtn);

        if (rule.isCustom) {
          const delBtn = document.createElement('button');
          delBtn.type = 'button';
          delBtn.className = 'ruleset-icon-btn danger';
          delBtn.dataset.deleteRuleset = rule.id;
          delBtn.title = 'Delete custom ruleset';
          delBtn.setAttribute('aria-label', `Delete ${rule.name}`);
          delBtn.textContent = '🗑';
          delBtn.addEventListener('click', (ev) => {
            ev.stopPropagation();
            customRulesets = customRulesets.filter((c) => c.id !== rule.id);
            pinnedRulesetIds.delete(rule.id);
            if (lastMatchConfig.preset === rule.id) {
              lastMatchConfig.preset = 'STANDARD';
            }
            saveCustomRulesets();
            savePinnedRulesets();
            syncPresetSelectors();
            renderHomeScreen();
          });
          actions.appendChild(delBtn);
        }

        card.appendChild(mainBtn);
        card.appendChild(actions);
        rulesetList.appendChild(card);
      }

      if (toggleBtn) {
        if (sortedRules.length > collapsedLimit) {
          toggleBtn.classList.remove('hidden');
          toggleBtn.textContent = showAllRulesets ? 'Show fewer' : `Show all (${sortedRules.length})`;
        } else {
          toggleBtn.classList.add('hidden');
        }
      }
    }

    // 4. Compete Tab: Daily date, daily progress badges & 6x2 AI Ladder
    const todayIso = localTodayIso();
    const dailyBadge = el('home-daily-date-badge');
    if (dailyBadge) dailyBadge.textContent = todayIso;
    renderDailyProgressBadges(todayIso);

    const beatenSet = new Set(browserStats.beatenLadderLevels || []);
    let nextTarget = 1;
    while (nextTarget <= 12 && beatenSet.has(nextTarget)) nextTarget++;
    const cleared = beatenSet.size;
    const ladderProg = el('home-ladder-progress-label');
    if (ladderProg) {
      ladderProg.textContent = cleared >= 12 ? 'All 12 AI levels cleared!' : `${cleared} / 12 levels cleared`;
    }
    const ladderFill = el('home-ladder-progress-fill');
    if (ladderFill) ladderFill.style.width = `${Math.round((Math.min(cleared, 12) / 12) * 100)}%`;

    const nextBtn = el('btn-ladder-challenge-next');
    if (nextBtn) nextBtn.textContent = `Challenge Level ${Math.min(nextTarget, 12)}`;

    const ladderGrid = el('home-ladder-grid');
    if (ladderGrid) {
      ladderGrid.textContent = '';
      for (let lvl = 1; lvl <= 12; lvl++) {
        const b = document.createElement('button');
        b.type = 'button';
        const isBeaten = beatenSet.has(lvl);
        const isNext = lvl === nextTarget && cleared < 12;
        b.className = `ladder-lvl-btn${isBeaten ? ' beaten' : ''}${isNext ? ' next-target' : ''}`;
        b.textContent = isBeaten ? `✓${lvl}` : `${lvl}`;
        b.title = `Challenge AI Level ${lvl}`;
        b.addEventListener('click', () => {
          lastMatchConfig.aiLevel = lvl;
          if (el('cfg-ai-level')) {
            el('cfg-ai-level').value = String(lvl);
            updateAiDifficultyPreview(lvl);
          }
          startModeSession({
            ...lastMatchConfig,
            gameMode: 'STANDARD',
            mode: 'SOLO_AI',
            playerCount: 2,
            aiLevel: lvl
          });
        });
        ladderGrid.appendChild(b);
      }
    }

    // 5. Progress Tab: Local Stats, Estimated Elo & Recent Games
    const sElo = el('stat-elo');
    if (sElo) sElo.textContent = `Estimated Elo: ${Math.round(Number(browserStats.elo) || 1200)}`;
    const sGames = el('stat-games');
    if (sGames) sGames.textContent = String(browserStats.games);
    const sWins = el('stat-wins');
    if (sWins) sWins.textContent = String(browserStats.wins);
    const sAvg = el('stat-avg-score');
    if (sAvg) {
      sAvg.textContent = browserStats.games > 0
        ? `${Math.round(browserStats.totalScore / browserStats.games)} pts`
        : '—';
    }
    const sBest = el('stat-best-word');
    if (sBest) {
      sBest.textContent = browserStats.bestWordScore > 0
        ? `${browserStats.bestWord} (${browserStats.bestWordScore})`
        : '—';
    }

    const recentList = el('home-recent-games-list');
    const tipsCard = el('home-quick-tips-card');
    if (recentList) {
      recentList.textContent = '';
      const entries = browserStats.recentGames || [];
      if (tipsCard) tipsCard.classList.toggle('hidden', entries.length > 0);
      for (const item of entries.slice(0, 6)) {
        const card = document.createElement('div');
        card.className = 'm3-card m3-card-elevated recent-game-card';
        const top = document.createElement('div');
        top.className = 'recent-game-top';
        const name = document.createElement('span');
        name.textContent = item.title || 'Match';
        const date = document.createElement('span');
        date.className = 'muted-label';
        date.textContent = item.date || '';
        top.appendChild(name);
        top.appendChild(date);
        const sc = document.createElement('div');
        sc.className = 'recent-game-scores';
        sc.textContent = item.summary || '';
        card.appendChild(top);
        card.appendChild(sc);
        recentList.appendChild(card);
      }
    }
  }

  function finishKey(state) {
    return `${state.rulesetName}|${state.turnNumber}|${(state.seats || []).map((s) => s.score).join(',')}`;
  }

  /** Whether a finished co-op game was won together, or null in games where players compete. */
  function coopResult(state) {
    if (state.special?.kind === 'COOP_CROSSWORD') return Boolean(state.special.coopVictory);
    if (state.growing?.variant === 'COOPERATIVE') return Boolean(state.growing.clearedChallenge);
    return null;
  }

  function recordFinishedMatchStats(state) {
    if (!state || state.status !== 'FINISHED') return;
    const key = finishKey(state);
    if (lastRecordedFinishKey === key) return;
    lastRecordedFinishKey = key;

    const localIdx = localSeatIndex();
    const mySeat = (state.seats || []).find((s) => s.seatIndex === localIdx) || state.seats?.[0];
    if (!mySeat) return;
    const eligibleSeats = (state.seats || []).filter((s) => !s.resigned);
    const rankingSeats = eligibleSeats.length > 0 ? eligibleSeats : (state.seats || []);
    const sorted = [...rankingSeats].sort((a, b) => b.score - a.score);
    // As on Android, a game with no opponent is neither won nor lost, and a team wins or loses together.
    const didWin = coopResult(state) ?? (!mySeat.resigned && (state.seats || []).length > 1 && (
      (sorted[0].seatIndex === mySeat.seatIndex && (sorted.length < 2 || sorted[0].score > sorted[1].score))
    ));

    browserStats.games += 1;
    const effectiveCfg = activeMatchConfig || lastMatchConfig;
    // A guest's own last setup says nothing about the match they joined, so check who is playing too.
    const humanCount = (state.seats || []).filter((s) => s.kind === 'HUMAN').length;
    const isStandardVsAi = state.modeFamily === 'STANDARD' && effectiveCfg.mode === 'SOLO_AI' && humanCount <= 1;
    if (isStandardVsAi && !state.eloFrozen) {
      const lvl = Number(effectiveCfg.aiLevel) || 5;
      const currentElo = Number(browserStats.elo) || 1200;
      const aiElo = 700 + lvl * 100;
      const expected = 1 / (1 + Math.pow(10, (aiElo - currentElo) / 400));
      const actual = didWin ? 1 : (sorted.length >= 2 && sorted[0].score === sorted[1].score && sorted[0].score === mySeat.score && !mySeat.resigned ? 0.5 : 0);
      browserStats.elo = Math.max(400, Math.round(currentElo + 24 * (actual - expected)));
    }
    if (didWin) {
      browserStats.wins += 1;
      if (isStandardVsAi) {
        const lvl = Number(effectiveCfg.aiLevel) || 5;
        if (!browserStats.beatenLadderLevels.includes(lvl)) {
          browserStats.beatenLadderLevels.push(lvl);
        }
      }
    }
    browserStats.totalScore += Number(mySeat.score) || 0;

    for (const h of state.history || []) {
      if (h.seatIndex === mySeat.seatIndex && h.scoreDelta > browserStats.bestWordScore && h.words?.length) {
        browserStats.bestWordScore = h.scoreDelta;
        browserStats.bestWord = h.words[0].word || '';
      }
    }

    const summary = (state.seats || []).map((s) => `${s.displayName}: ${s.score}`).join(' • ');
    browserStats.recentGames.unshift({
      title: state.rulesetName || 'Match',
      summary,
      date: localTodayIso()
    });
    browserStats.recentGames = browserStats.recentGames.slice(0, 10);
    saveBrowserStats();
    recordDailyProgress(state, didWin, Number(mySeat.score) || 0);
    // Finishing Rack Practice, a live mode or a multiplayer match leaves the saved game alone.
    if (activeMatchJournal) clearSavedActiveMatch();
  }

  function syncMpInDevToggleButtons() {
    for (const id of ['btn-mp-host-in-dev-toggle', 'btn-mp-lobby-in-dev-toggle']) {
      const btn = el(id);
      if (btn) btn.setAttribute('aria-expanded', showMpInDevModes ? 'true' : 'false');
    }
  }

  function refreshMultiplayerModeSelects(preferredHostMode, preferredLobbyMode, { allowAutoExpand = true } = {}) {
    if (!catalog) return;
    const allMpModes = (catalog.modes || []).filter((m) => m.supportsMultiplayer);
    const desiredHost = preferredHostMode || el('mp-host-mode')?.value || catalog.defaultModeId || 'STANDARD';
    const desiredLobby = preferredLobbyMode || el('mp-lobby-mode')?.value || catalog.defaultModeId || 'STANDARD';
    if (allowAutoExpand && (catalogMode(desiredHost)?.isInDevelopment || catalogMode(desiredLobby)?.isInDevelopment)) {
      showMpInDevModes = true;
    }
    const visibleMpModes = showMpInDevModes
      ? allMpModes
      : allMpModes.filter((m) => !m.isInDevelopment);
    const fallback = catalog.defaultModeId || 'STANDARD';
    const nextHost = visibleMpModes.some((m) => m.id === desiredHost) ? desiredHost : fallback;
    const nextLobby = visibleMpModes.some((m) => m.id === desiredLobby) ? desiredLobby : fallback;
    populateSelectOptions(el('mp-host-mode'), visibleMpModes, 'id', (m) => m.title, nextHost);
    populateSelectOptions(el('mp-lobby-mode'), visibleMpModes, 'id', (m) => m.shortTitle || m.title, nextLobby);
    syncMpInDevToggleButtons();
    const hostDesc = catalogMode(nextHost);
    el('mp-host-preset-field')?.classList.toggle('hidden', !hostDesc?.usesPresets);
    el('mp-host-shifty-options')?.classList.toggle('hidden', nextHost !== 'SHIFTY');
  }

  function syncHomeInDevToggle() {
    const btn = el('btn-home-in-dev-toggle');
    const panel = el('home-in-dev-modes-panel');
    if (btn) btn.setAttribute('aria-expanded', homeInDevExpanded ? 'true' : 'false');
    if (panel) panel.classList.toggle('hidden', !homeInDevExpanded);
  }

  function renderModeCards() {
    const grid = el('mode-cards-grid');
    if (!grid) return;
    grid.textContent = '';
    let list;
    if (setupFocusMode && setupFocusMode.startsWith('GROWING_')) {
      list = (catalog?.modes || []).filter((m) => m.id.startsWith('GROWING_'));
    } else if (setupFocusMode) {
      list = (catalog?.modes || []).filter((m) => m.id === setupFocusMode);
    } else {
      list = (catalog?.modes || []).filter((m) => m.categoryId === hubCategory);
    }
    for (const item of list) {
      const card = document.createElement('button');
      card.type = 'button';
      card.className = 'mode-card';
      if (hubSelectedMode === item.id) card.classList.add('selected');
      const titleRow = document.createElement('div');
      titleRow.className = 'mode-card-header';
      const title = document.createElement('div');
      title.className = 'mode-card-title';
      title.textContent = item.title;
      titleRow.appendChild(title);
      if (item.isInDevelopment) {
        const badge = document.createElement('span');
        badge.className = 'pill pill-tertiary mode-card-badge';
        badge.textContent = 'In Development';
        titleRow.appendChild(badge);
      }
      const desc = document.createElement('div');
      desc.className = 'mode-card-desc';
      desc.textContent = item.description;
      card.appendChild(titleRow);
      card.appendChild(desc);
      card.addEventListener('click', () => {
        hubSelectedMode = item.id;
        if (hubSelectedMode === 'ITEM_MODE') {
          applyModeSelectionToSeatKinds('SOLO_AI', el('cfg-players')?.value || 2);
        } else if (hubSelectedMode === 'GROWING_COMPETITIVE') {
          syncGrowingAiCountOptions();
          syncSeatKindsFromGrowingAiCount();
        } else if (isSeatMixableMode(hubSelectedMode) && el('cfg-mode')?.value !== 'MIXED') {
          applyModeSelectionToSeatKinds(el('cfg-mode')?.value || 'SOLO_AI', el('cfg-players')?.value || 2);
        }
        renderModeCards();
        updateSetupFieldVisibility();
      });
      grid.appendChild(card);
    }
  }

  function updateSetupFieldVisibility() {
    const meta = catalogMode(hubSelectedMode) || {
      isSoloOnly: false,
      usesPresets: true,
      usesBoardSize: false,
      usesCoopTarget: false,
      usesGrowingDecay: false,
      usesThemeOptions: false,
      usesGridlockSize: false,
      usesPracticeOptions: false,
      usesLanguage: true,
      alwaysNeedsAi: false,
      supportsAiStyle: true,
      isInDevelopment: false
    };
    const isSoloOnly = Boolean(meta.isSoloOnly);
    const isFfa = hubSelectedMode === 'FREE_FOR_ALL' || hubSelectedMode === 'FFA_GROWING';
    const isItemMode = hubSelectedMode === 'ITEM_MODE';
    const isShiftyMode = hubSelectedMode === 'SHIFTY';
    const isGrowingCoop = hubSelectedMode === 'GROWING_COOPERATIVE';
    const isGrowingComp = hubSelectedMode === 'GROWING_COMPETITIVE';
    const isGrowingAny = hubSelectedMode === 'GROWING_SOLO' || isGrowingCoop || isGrowingComp;
    const isCoopCrossword = hubSelectedMode === 'COOP_CROSSWORD';
    const isThemeMode = hubSelectedMode === 'THEME_MODE';
    const isStandard = hubSelectedMode === 'STANDARD';
    const selectedPresetId = el('cfg-preset')?.value || 'STANDARD';
    const isShiftyPreset = isShiftyMode || (isStandard && selectedPresetId === 'SHIFTY_BOARD');

    // Only Standard mode supports 1P Solo Solitaire (matches Android setup screens)
    const cfgModeEl = el('cfg-mode');
    if (cfgModeEl) {
      const solitaireOpt = Array.from(cfgModeEl.options || []).find((o) => o.value === 'SOLO_SOLITAIRE');
      if (solitaireOpt) solitaireOpt.disabled = !isStandard;
      if (!isStandard && cfgModeEl.value === 'SOLO_SOLITAIRE') {
        cfgModeEl.value = isGrowingCoop ? 'PASS_AND_PLAY' : 'SOLO_AI';
      }
      if (isFfa || isItemMode) {
        cfgModeEl.value = 'SOLO_AI';
      } else if (isGrowingCoop) {
        cfgModeEl.value = 'PASS_AND_PLAY';
      }
    }

    if (isGrowingComp) {
      syncGrowingAiCountOptions();
      syncSeatKindsFromGrowingAiCount();
    }

    const modeVal = cfgModeEl?.value || 'SOLO_AI';
    const effectivePlayers = isCoopCrossword
      ? 2
      : (modeVal === 'SOLO_SOLITAIRE' ? 1 : Math.max(2, Math.min(4, Number(el('cfg-players')?.value) || 2)));
    const showSeatRoster = isSeatMixableMode(hubSelectedMode) && !isSoloOnly && modeVal !== 'SOLO_SOLITAIRE' && effectivePlayers >= 2;
    if (showSeatRoster) {
      renderSetupSeatRoster(effectivePlayers, { isGrowingComp, isItemMode });
    }
    const rosterAiCount = showSeatRoster
      ? cfgSeatKinds.slice(1, effectivePlayers).filter((k) => k === 'AI').length
      : 0;
    const needsAi = showSeatRoster
      ? rosterAiCount > 0
      : (!isGrowingCoop && (Boolean(meta.alwaysNeedsAi) || (!isSoloOnly && modeVal === 'SOLO_AI')));

    el('setup-in-dev-badge')?.classList.toggle('hidden', !meta.isInDevelopment);
    el('cfg-match-type-field')?.classList.toggle('hidden', isSoloOnly || isFfa || isItemMode || isGrowingCoop || isGrowingComp);
    el('cfg-players-field')?.classList.toggle('hidden', isSoloOnly || isCoopCrossword || modeVal === 'SOLO_SOLITAIRE');
    el('cfg-seat-roster-section')?.classList.toggle('hidden', !showSeatRoster);
    el('cfg-growing-ai-count-field')?.classList.toggle('hidden', !isGrowingComp);
    el('cfg-preset-field')?.classList.toggle('hidden', !meta.usesPresets || setupFocusMode === 'SHIFTY_BOARD');
    el('cfg-shifty-section')?.classList.toggle('hidden', !isShiftyPreset);
    el('cfg-language-field')?.classList.toggle('hidden', !meta.usesLanguage);
    el('cfg-ai-section')?.classList.toggle('hidden', !needsAi);
    el('cfg-style-field')?.classList.toggle('hidden', !needsAi || !meta.supportsAiStyle);

    const showBoardSize = (!isShiftyMode && Boolean(meta.usesBoardSize)) || isFfa;
    if (showBoardSize) {
      syncBoardSizeOptionsForMode(hubSelectedMode);
    }
    el('cfg-board-size-field')?.classList.toggle('hidden', !showBoardSize);
    el('cfg-coop-target-field')?.classList.toggle('hidden', !meta.usesCoopTarget);
    el('cfg-growing-coop-note')?.classList.toggle('hidden', !isGrowingCoop);
    el('cfg-growing-show-racks-field')?.classList.toggle('hidden', !isGrowingCoop);
    el('cfg-growing-decay-field')?.classList.toggle('hidden', !meta.usesGrowingDecay);
    el('cfg-growing-milestones-section')?.classList.toggle('hidden', !isGrowingAny);
    el('cfg-item-vault-section')?.classList.toggle('hidden', !isItemMode);
    const decayStyleField = el('cfg-growing-decay-style-field');
    if (decayStyleField) {
      decayStyleField.classList.toggle('hidden', !meta.usesGrowingDecay || !el('cfg-hard-decay').checked);
    }
    el('cfg-theme-cat-field')?.classList.toggle('hidden', !meta.usesThemeOptions);
    el('cfg-theme-rack-field')?.classList.toggle('hidden', !meta.usesThemeOptions);
    el('cfg-theme-custom-field')?.classList.toggle('hidden', !meta.usesThemeOptions);
    el('cfg-custom-dict-field')?.classList.toggle('hidden', isThemeMode || !meta.usesLanguage);
    el('cfg-gridlock-size-field')?.classList.toggle('hidden', !meta.usesGridlockSize);
    el('cfg-practice-sub-field')?.classList.toggle('hidden', !meta.usesPracticeOptions);

    if (meta.usesThemeOptions) {
      updateCustomThemeWordCount();
    }
    if (isShiftyPreset) {
      syncCfgShiftyUi();
    }
  }

  function updateAiDifficultyPreview(level) {
    const profile = catalog?.aiLevels?.find((p) => p.level === level);
    if (!profile) return;
    el('cfg-ai-label').textContent = profile.label;
    el('cfg-ai-summary').textContent = profile.summary;
  }

  async function startModeSession(config, isMultiplayerHostStart = false) {
    if (!isMultiplayerHostStart && !(confirmLeavingRoom() && confirmReplacingGame(config?.gameMode, config?.customDictFile))) {
      return { ok: false, cancelled: true };
    }
    const reqGen = ++setupRequestGeneration;
    const prevMatchState = matchState;
    const prevScreen = activeScreen;
    const { customDictFile = null, ...rawConfig } = config || {};
    const normalizedConfig = {
      ...rawConfig,
      gameMode: normalizeModeId(rawConfig.gameMode)
    };
    if (!prevMatchState) {
      setActiveScreen('match');
      el('board-loading').classList.remove('hidden');
      el('board-grid').classList.add('hidden');
      el('gridlock-stage').classList.add('hidden');
      el('practice-stage').classList.add('hidden');
      el('board-frame').classList.remove('hidden');
      setLoadingMessage(`Loading ${(normalizedConfig.language || 'en').toUpperCase()} dictionary…`);
    } else {
      setCommentary(null, `Loading ${(normalizedConfig.language || 'en').toUpperCase()} dictionary…`);
    }

    try {
      const lang = normalizedConfig.language || 'en';
      forgetCustomDictionaries();
      if (normalizedConfig.gameMode !== 'THEME_MODE') {
        if (customDictFile) {
          if (!prevMatchState) setLoadingMessage(`Importing ${customDictFile.name}…`);
          const buf = await customDictFile.arrayBuffer();
          if (reqGen !== setupRequestGeneration) return { ok: false, cancelled: true };
          const bytes = new Uint8Array(buf);
          const isGzip = bytes.length >= 2 && bytes[0] === 0x1f && bytes[1] === 0x8b;
          const text = isGzip ? await decompressGzip(new Response(buf)) : new TextDecoder('utf-8').decode(bytes);
          if (reqGen !== setupRequestGeneration) return { ok: false, cancelled: true };
          const dictRes = callJson(wasm.loadLexicon, lang, customDictFile.name, text);
          if (!dictRes.ok) {
            throw new Error(dictRes.error || `Could not import ${customDictFile.name}`);
          }
          languageLoadEpoch.set(lang, (languageLoadEpoch.get(lang) || 0) + 1);
          languageLoadEpoch.set(dictRes.languageCode, (languageLoadEpoch.get(dictRes.languageCode) || 0) + 1);
          loadedLanguages.add(dictRes.languageCode);
          customDictLanguages.add(dictRes.languageCode);
        } else {
          await ensureLanguageLoaded(lang);
          if (reqGen !== setupRequestGeneration) return { ok: false, cancelled: true };
        }
        if (
          normalizedConfig.gameMode === 'STANDARD' &&
          normalizedConfig.preset === 'BILINGUAL_EN_ES' &&
          (lang === 'en' || lang === 'es')
        ) {
          const companionLang = lang === 'en' ? 'es' : 'en';
          await ensureLanguageLoaded(companionLang);
          if (reqGen !== setupRequestGeneration) return { ok: false, cancelled: true };
        }
      }
      if (reqGen !== setupRequestGeneration) return { ok: false, cancelled: true };
      const payload = {
        ...normalizedConfig,
        seed: normalizedConfig.seed || Date.now()
      };
      let resolvedCustomRuleObj = null;
      if (normalizedConfig.gameMode === 'STANDARD') {
        if (normalizedConfig.customRuleset) {
          if (typeof normalizedConfig.customRuleset === 'string') {
            payload.customRuleset = normalizedConfig.customRuleset;
            try { resolvedCustomRuleObj = JSON.parse(normalizedConfig.customRuleset); } catch { /* ignore */ }
          } else {
            resolvedCustomRuleObj = normalizedConfig.customRuleset;
            payload.customRuleset = JSON.stringify(normalizedConfig.customRuleset);
          }
        } else {
          const selectedRule = findRulesetById(normalizedConfig.preset);
          if (selectedRule?.isCustom) {
            resolvedCustomRuleObj = selectedRule;
            payload.customRuleset = JSON.stringify(selectedRule);
          }
        }
      }
      if (normalizedConfig.gameMode !== 'THEME_MODE' && resolvedCustomRuleObj) {
        const extraLangs = Array.isArray(resolvedCustomRuleObj.languageCodes)
          ? resolvedCustomRuleObj.languageCodes
          : (resolvedCustomRuleObj.language ? [resolvedCustomRuleObj.language] : []);
        for (const extraLang of extraLangs) {
          if (extraLang && extraLang !== lang) {
            try {
              await ensureLanguageLoaded(extraLang);
            } catch (err) {
              if (!resolvedCustomRuleObj.freePlayHonorRules) throw err;
            }
            if (reqGen !== setupRequestGeneration) return { ok: false, cancelled: true };
          }
        }
      }
      const isShiftyLaunch = normalizedConfig.gameMode === 'SHIFTY' ||
        normalizedConfig.shiftyOverrideActive ||
        normalizedConfig.preset === 'SHIFTY_BOARD';
      if (!catalogMode(normalizedConfig.gameMode)?.usesBoardSize && !isShiftyLaunch) {
        delete payload.boardSize;
      }
      if (!isShiftyLaunch) {
        delete payload.shiftyBoardSize;
        delete payload.shiftyIntervalTurns;
        delete payload.shiftyLineShiftsEnabled;
        delete payload.shiftyRingRotationEnabled;
        delete payload.shiftyRingCenterOnly;
      }
      delete payload.shiftyOverrideActive;
      const res = callJson(wasm.startMode, JSON.stringify(payload));
      if (reqGen !== setupRequestGeneration) return { ok: false, cancelled: true };
      if (!res.ok) {
        throw new Error(res.error || 'Could not start mode');
      }
      if (!isMultiplayerHostStart && mp && mp.isActive()) {
        mp.leaveRoom();
      }
      stopTicker();
      setActiveScreen('match');
      const {
        customRuleset: _ephemeralCustomRuleset,
        aiCount: _ephemeralAiCount,
        seats: _ephemeralSeats,
        shiftyOverrideActive,
        shiftyBoardSize,
        shiftyIntervalTurns,
        shiftyLineShiftsEnabled,
        shiftyRingRotationEnabled,
        shiftyRingCenterOnly,
        ...persistedConfig
      } = normalizedConfig;
      const persistedWithoutShiftyBoardSize = { ...persistedConfig };
      if (shiftyOverrideActive && !catalogMode(normalizedConfig.gameMode)?.usesBoardSize) {
        delete persistedWithoutShiftyBoardSize.boardSize;
      }
      // Shifty is a mode, not a board to remember: Quick Play keeps the board that Home shows.
      if (isShiftyLaunch) persistedWithoutShiftyBoardSize.preset = lastMatchConfig.preset;
      lastMatchConfig = { ...lastMatchConfig, ...persistedWithoutShiftyBoardSize };
      activeMatchConfig = {
        ...(shiftyOverrideActive
          ? {
              ...lastMatchConfig,
              preset: normalizedConfig.preset,
              ...(normalizedConfig.boardSize !== undefined ? { boardSize: normalizedConfig.boardSize } : {}),
              shiftyOverrideActive: true,
              shiftyBoardSize,
              shiftyIntervalTurns,
              shiftyLineShiftsEnabled,
              shiftyRingRotationEnabled,
              shiftyRingCenterOnly
            }
          : { ...lastMatchConfig, preset: normalizedConfig.preset ?? lastMatchConfig.preset }),
        ...(_ephemeralAiCount !== undefined ? { aiCount: _ephemeralAiCount } : {}),
        ...(Array.isArray(_ephemeralSeats) ? { seats: _ephemeralSeats } : {})
      };
      activeCustomDictFile = customDictFile;
      lastRecordedFinishKey = null;
      matchState = res.state;
      matchIsHosted = false;
      matchIsFromRoom = false;
      clearTransientTurnUi();
      if (!isMultiplayerHostStart) maybeStartLesson();

      if (!isMultiplayerHostStart && isPersistableMode(normalizedConfig.gameMode) && !customDictFile && matchState.status === 'IN_PROGRESS') {
        activeMatchJournal = {
          version: 1,
          savedAt: Date.now(),
          // A Daily keeps the date it was started on, so it can be resumed after midnight.
          config: { ...payload, ...(dailyIsoDateOf(matchState) ? { isoDate: dailyIsoDateOf(matchState) } : {}) },
          activeMatchConfig: { ...activeMatchConfig },
          actions: [],
          summary: buildSavedSummary(matchState)
        };
        savedMatchError = '';
        saveActiveMatchJournal();
      } else {
        // This match can't be saved, so keep the earlier saved game for later.
        activeMatchJournal = null;
      }
      hostedMatchJournal = isMultiplayerHostStart && isPersistableMode(normalizedConfig.gameMode)
        ? { version: 1, config: payload, activeMatchConfig: { ...activeMatchConfig }, actions: [] }
        : null;

      el('board-loading').classList.add('hidden');
      setCommentary(null, defaultModeWelcome(matchState));
      renderAll();
      if (!isMultiplayerHostStart) {
        maybeRunAiTurn();
        ensureTickerRunning();
      }
      return { ok: true, state: matchState };
    } catch (err) {
      if (reqGen !== setupRequestGeneration) return { ok: false, cancelled: true };
      if (prevMatchState && matchState === prevMatchState) {
        el('board-loading').classList.add('hidden');
        setActiveScreen(prevScreen);
        setLoadingMessage(`Error: ${err.message}`);
        setCommentary(null, `Error: ${err.message}`);
        if (prevScreen === 'match') {
          renderAll();
        }
        ensureTickerRunning();
      } else {
        setLoadingMessage(`Error: ${err.message}`);
      }
      return { ok: false, error: err.message };
    }
  }

  function clearTransientTurnUi() {
    clearDraft();
    peelSelectedCoords = [];
    selectedRackTileId = null;
    cursor = null;
    gridlockSelectedCoord = null;
    gridlockHighlightedWordKey = null;
    swapMode = false;
    giftMode = false;
    swapSelectedIds.clear();
    practiceDraftText = '';
    hookSelectedLetters.clear();
    aiBusy = false;
  }

  function defaultModeWelcome(st) {
    const byKind = catalogMode(st.modeKind) || catalogMode(st.modeFamily);
    return byKind?.welcomeMessage || 'Play your opening word through the center Start Zone.';
  }

  function setCommentary(speaker, text) {
    const container = el('commentary-body');
    container.textContent = '';
    if (speaker) {
      const sp = document.createElement('div');
      sp.className = 'commentary-speaker';
      sp.textContent = speaker;
      container.appendChild(sp);
    }
    const p = document.createElement('p');
    p.style.margin = '0';
    p.textContent = text;
    container.appendChild(p);
  }

  function showReactionToast(text) {
    const toast = el('reaction-toast');
    if (!toast) return;
    toast.textContent = text;
    toast.classList.remove('hidden');
    if (reactionTimeout) clearTimeout(reactionTimeout);
    reactionTimeout = setTimeout(() => toast.classList.add('hidden'), 3200);
  }

  function renderAll() {
    if (!matchState) return;
    const isPractice = matchState.modeFamily === 'RACK_PRACTICE';
    const isGridlock = matchState.modeFamily === 'GRIDLOCK';
    const isBoardClear = matchState.modeFamily === 'DAILY_BOARD_CLEAR';
    const isPuzzle = matchState.modeFamily === 'DAILY_PUZZLE';
    const hideBagBtn = isPractice || isGridlock || isBoardClear || isPuzzle;
    const hideScoreboard = isPractice || isGridlock || isBoardClear || isPuzzle;
    const hideCommentary = isPractice || isGridlock || isBoardClear || isPuzzle;
    const hideHistory = isPractice || isGridlock || isPuzzle;
    const hideFeedStack = hideCommentary && hideHistory && !(mp && mp.isActive());

    el('board-frame').classList.toggle('hidden', isPractice);
    el('practice-stage').classList.toggle('hidden', !isPractice);
    el('board-coord-shell')?.classList.toggle('hidden', isPractice || isGridlock);
    el('board-grid').classList.toggle('hidden', isPractice || isGridlock);
    el('gridlock-stage').classList.toggle('hidden', !isGridlock);
    el('board-zoom')?.classList.toggle('hidden', isPractice || isGridlock);
    el('preview-bar').classList.toggle('hidden', isPractice || isGridlock);
    el('rack-dock').classList.toggle('hidden', isPractice);
    el('rack-row').classList.toggle('hidden', isBoardClear || isGridlock || isPractice);
    el('action-bar')?.classList.toggle('hidden', isGridlock);
    el('scoreboard')?.classList.toggle('hidden', hideScoreboard);
    document.querySelector('.pane-divider')?.classList.toggle('hidden', hideScoreboard);
    el('btn-bag')?.classList.toggle('hidden', hideBagBtn);
    el('commentary-panel')?.classList.toggle('hidden', hideCommentary);
    el('history-panel')?.classList.toggle('hidden', hideHistory);
    document.querySelector('.match-feed-stack')?.classList.toggle('hidden', hideFeedStack);

    renderHeader();
    renderScoreboard();
    renderModeHud();
    renderDraftMarket();
    renderItemTray();
    renderBanners();

    if (isPractice) {
      renderPracticeStage();
      el('btn-hint')?.classList.add('hidden');
      el('btn-resign')?.classList.add('hidden');
      el('btn-export-replay-html')?.classList.add('hidden');
      el('btn-export-replay-json')?.classList.add('hidden');
      document.querySelector('#match-overflow-menu .m3-menu-divider')?.classList.add('hidden');
    } else if (isGridlock) {
      renderGridlockStage();
    } else {
      renderBoard();
    }

    if (!isPractice) {
      renderRack();
      refreshPreview();
      updateActionButtons();
    }
    renderSideFeeds();
    renderHistory();
    // Again, now that the rack and its buttons have the height they will keep.
    layoutBoardView();
    // A room's game goes on while this player is on Home, so the Continue card has to keep up.
    if (activeScreen === 'home') renderResumeCard();
  }

  function renderHeader() {
    const isGridlock = matchState.modeFamily === 'GRIDLOCK' && matchState.gridlock;
    const isPractice = matchState.modeFamily === 'RACK_PRACTICE';
    const isPuzzle = matchState.modeFamily === 'DAILY_PUZZLE' && matchState.dailyPuzzle;
    const isBoardClear = matchState.modeFamily === 'DAILY_BOARD_CLEAR' && matchState.boardClear;
    const topo = matchState.wrapH && matchState.wrapV
      ? ' · Torus'
      : matchState.wrapH
        ? ' · H-Wrap'
        : '';
    const dims = !isGridlock && matchState.board.width > 0 ? ` (${matchState.board.width}×${matchState.board.height}${topo})` : '';
    el('active-ruleset-pill').textContent = `${matchState.rulesetName}${dims}`;
    const bagSub = el('topbar-bag-text');
    if (bagSub) {
      if (isGridlock) {
        const gl = matchState.gridlock;
        bagSub.textContent = `${gl.wordCount} word${gl.wordCount === 1 ? '' : 's'} · ${gl.shiftsUsed} shift${gl.shiftsUsed === 1 ? '' : 's'}`;
      } else if (isPractice) {
        bagSub.textContent = `${matchState.languageCode.toUpperCase()} · ${matchState.dictionaryWordCount.toLocaleString()} words`;
      } else if (isPuzzle) {
        const dp = matchState.dailyPuzzle;
        bagSub.textContent = dp.attempt?.isValid
          ? `Solved · ${dp.attempt.score} pts`
          : 'One-move puzzle';
      } else if (isBoardClear) {
        const bc = matchState.boardClear;
        bagSub.textContent = `${bc.clearedPercent}% cleared · ${bc.movesRemaining} move${bc.movesRemaining === 1 ? '' : 's'} left`;
      } else {
        bagSub.textContent = matchState.board.width > 0 ? `${matchState.remainingBagCount} tiles left` : '';
      }
    }
    el('bag-count-badge').textContent = String(matchState.remainingBagCount);
    el('dict-badge').textContent =
      `${matchState.languageCode.toUpperCase()} · ${matchState.dictionaryWordCount.toLocaleString()} words`;
    el('turn-counter').textContent = matchState.modeFamily === 'GRIDLOCK'
      ? `Shifts: ${matchState.gridlock?.shiftsUsed || 0}`
      : matchState.modeFamily === 'DAILY_BOARD_CLEAR'
        ? `${matchState.history?.length || 0} peeled`
        : `Turn ${matchState.turnNumber}`;
  }

  function renderScoreboard() {
    const sb = el('scoreboard');
    sb.textContent = '';
    const myIdx = localSeatIndex();
    const isSoloSeat = (matchState.seats?.length || 0) === 1;
    sb.classList.toggle('is-crowded', (matchState.seats?.length || 0) > 2);
    for (const seat of matchState.seats) {
      const card = document.createElement('div');
      card.className = 'seat-card';
      if (seat.isActive) card.classList.add('active');
      if (seat.resigned) card.classList.add('resigned');

      const info = document.createElement('div');
      info.className = 'seat-info';

      const nameRow = document.createElement('div');
      nameRow.className = 'seat-name-row';
      if (seat.isActive && !isSoloSeat) {
        const dot = document.createElement('span');
        dot.className = 'seat-active-dot';
        dot.setAttribute('aria-hidden', 'true');
        nameRow.appendChild(dot);
      }

      const name = document.createElement('div');
      name.className = 'seat-name';
      const youTag = (mp && mp.isActive() && seat.seatIndex === myIdx) ? ' (You)' : '';
      name.textContent = `${seat.displayName}${youTag}`;
      nameRow.appendChild(name);

      const meta = document.createElement('div');
      meta.className = 'seat-meta';
      const parts = [];
      if (!isSoloSeat) {
        parts.push(seat.kind === 'AI' ? `AI Lv.${seat.aiTier || 5}` : 'Human');
        if (seat.resigned) parts.push('Resigned');
        else if (seat.botPhase) parts.push(seat.botPhase.toLowerCase());
        else if (seat.isActive && !matchState.simultaneousPlay) parts.push(seat.kind === 'AI' ? 'Thinking…' : 'Active');
        else parts.push(`${seat.rackCount} tiles`);
      } else if (seat.rackCount > 0) {
        parts.push(`${seat.rackCount} in rack`);
      }

      if (matchState.special?.kind === 'TERRITORY') parts.push(`${seat.claimedTerritory || 0} sq`);
      if (matchState.special?.kind === 'BOMB_SQUARES' && seat.bombsDefused > 0) parts.push(`💣${seat.bombsDefused}`);
      if (matchState.modeFamily === 'ITEM_MODE') parts.push(`◆${seat.itemCount || 0}`);
      if (matchState.modeFamily === 'GROWING_BOARD' && seat.unlockedSize) parts.push(`${seat.unlockedSize}×${seat.unlockedSize}`);

      meta.textContent = parts.join(' · ');

      info.appendChild(nameRow);
      if (parts.length) info.appendChild(meta);

      const score = document.createElement('div');
      score.className = 'seat-score';
      score.textContent = String(seat.score);

      card.appendChild(info);
      card.appendChild(score);
      sb.appendChild(card);
    }
  }

  function makeChip(text, tone = '') {
    const span = document.createElement('span');
    span.className = tone ? `hud-chip ${tone}` : 'hud-chip';
    span.textContent = text;
    return span;
  }

  function makeProgress(percent, danger = false) {
    const track = document.createElement('div');
    track.className = 'hud-progress-track';
    const fill = document.createElement('div');
    fill.className = danger ? 'hud-progress-fill danger' : 'hud-progress-fill';
    fill.style.width = `${Math.max(0, Math.min(100, percent))}%`;
    track.appendChild(fill);
    return track;
  }

  function formatClock(ms) {
    const totalSec = Math.max(0, Math.ceil((ms || 0) / 1000));
    const m = Math.floor(totalSec / 60);
    const s = totalSec % 60;
    return `${m}:${String(s).padStart(2, '0')}`;
  }

  function formatClockMs(ms) {
    const neg = ms < 0;
    const totalSec = Math.ceil(Math.abs(ms) / 1000);
    const mins = Math.floor(totalSec / 60);
    const secs = totalSec % 60;
    return `${neg ? '-' : ''}${mins}:${String(secs).padStart(2, '0')}`;
  }

  function renderModeHud() {
    const hud = el('mode-hud');
    hud.textContent = '';
    const fam = matchState.modeFamily;
    const hasStandardClock = Boolean(matchState.matchClock && matchState.matchClock.mode !== 'NONE');
    const hasPendingChallenge = Boolean(matchState.pendingChallenge);

    if (fam === 'STANDARD' && !matchState.dailyIsoDate && !hasStandardClock && !hasPendingChallenge) {
      hud.classList.add('hidden');
      return;
    }

    const row = document.createElement('div');
    row.className = 'hud-row';
    const chips = document.createElement('div');
    chips.className = 'hud-chips';

    if (fam === 'STANDARD' || fam === 'DAILY_MATCH' || matchState.dailyIsoDate) {
      if (matchState.dailyIsoDate) {
        chips.appendChild(makeChip(`Daily ${matchState.dailyIsoDate}`, 'accent'));
        if (matchState.dailyTheme) chips.appendChild(makeChip(`Theme: ${matchState.dailyTheme}`, 'gold'));
      }
      if (hasStandardClock) {
        const remMs = Number(matchState.matchClock.activeRemainingMs) || 0;
        const clockLbl = matchState.matchClock.mode === 'CHESS_CLOCK' ? 'Chess Clock' : 'Turn Clock';
        chips.appendChild(makeChip(`⏱ ${clockLbl}: ${formatClockMs(remMs)}`, remMs <= 10000 ? 'danger' : 'accent'));
      }
      if (hasPendingChallenge) {
        const pc = matchState.pendingChallenge;
        const wordsText = (pc.formedWords || []).join(', ');
        chips.appendChild(makeChip(`⚖ Challengeable: ${wordsText} (${pc.moverName})`, 'gold'));
      }
      row.appendChild(chips);
      hud.appendChild(row);
      hud.classList.remove('hidden');
      return;
    }

    if (fam === 'DUPLICATE' && matchState.duplicate) {
      const d = matchState.duplicate;
      chips.appendChild(makeChip(`Round ${d.roundNumber}`, 'accent'));
      chips.appendChild(makeChip(`Efficiency: ${d.efficiencyPercent}%`, 'gold'));
      if (d.lastOutcome) {
        chips.appendChild(makeChip(`Last: You +${d.lastOutcome.humanScore} vs AI +${d.lastOutcome.aiScore}`));
      }
      row.appendChild(chips);
      hud.appendChild(row);
      hud.classList.remove('hidden');
      return;
    }

    if (fam === 'SPECIAL' && matchState.special) {
      const sp = matchState.special;
      chips.appendChild(makeChip(sp.kind.replace(/_/g, ' '), 'accent'));
      if (sp.kind === 'COOP_CROSSWORD') {
        chips.appendChild(makeChip(`Team: ${sp.combinedTeamScore} / ${sp.coopTargetScore}`, 'gold'));
        chips.appendChild(makeChip(`Gifts left: ${sp.giftsForViewer}`));
        row.appendChild(chips);
        hud.appendChild(row);
        hud.appendChild(makeProgress((sp.combinedTeamScore / Math.max(1, sp.coopTargetScore)) * 100));
        hud.classList.remove('hidden');
        return;
      }
      if (sp.kind === 'KING_OF_THE_HILL') {
        chips.appendChild(makeChip(`👑 Crown moves in ${sp.turnsUntilCrownMoves} turn(s)`, 'gold'));
      } else if (sp.kind === 'BOMB_SQUARES') {
        chips.appendChild(makeChip(`💣 Active Bombs: ${sp.bombs.length}`, sp.bombs.length ? 'danger' : ''));
      } else if (sp.kind === 'THEME_MODE') {
        chips.appendChild(makeChip(`Deck: ${sp.customThemeName || sp.themeCategory}`, 'gold'));
      } else if (sp.kind === 'TERRITORY') {
        chips.appendChild(makeChip(`Claimed: ${sp.territory.length} squares`));
      }
      row.appendChild(chips);
      hud.appendChild(row);
      hud.classList.remove('hidden');
      return;
    }

    if (fam === 'ITEM_MODE' && matchState.itemMode) {
      const im = matchState.itemMode;
      chips.appendChild(makeChip('Item Mode', 'accent'));
      if (im.isFrenzyActive) {
        chips.appendChild(makeChip(`⚡ BLITZ FRENZY ${formatClock(im.frenzyRemainingMs)}`, 'danger'));
      }
      if (im.overwriteArmed) chips.appendChild(makeChip('⬆ Stacker Armed', 'gold'));
      if (im.doubleWordArmed) chips.appendChild(makeChip('2× Golden Word Armed', 'gold'));
      if (im.cagedWordsArmed) chips.appendChild(makeChip('🔒 Cage Armed', 'gold'));
      if (im.islandAnchorArmed) chips.appendChild(makeChip('🏝 Island Anchor Armed', 'gold'));
      for (const b of im.bannedLetters || []) {
        chips.appendChild(makeChip(`🚫 ${b.letter} (${b.turns}t)`, 'danger'));
      }
      row.appendChild(chips);

      if (im.hasBannedTilesOnRack && canHumanAct()) {
        const freeExBtn = document.createElement('button');
        freeExBtn.type = 'button';
        freeExBtn.className = 'btn btn-accent-outline btn-sm';
        freeExBtn.textContent = 'Free Swap Banned';
        freeExBtn.addEventListener('click', () => dispatchAction({ type: 'FREE_EXCHANGE_BANNED' }));
        row.appendChild(freeExBtn);
      }
      hud.appendChild(row);

      if (im.isFrenzyActive) {
        hud.appendChild(makeProgress((im.frenzyRemainingMs / 25000) * 100, true));
      }
      if (im.bagRevealed) {
        chips.appendChild(makeChip('🔍 Bag X-Ray Active', 'gold'));
      }
      if (im.peekedSeat) {
        const peekRow = document.createElement('div');
        peekRow.className = 'muted-label';
        const seatName = matchState.seats[im.peekedSeat.seatIndex]?.displayName || 'Opponent';
        const letters = im.peekedSeat.tiles.map((t) => t.symbol).join(' ');
        peekRow.textContent = `👁 Spyglass (${seatName}, ${im.peekedSeat.turnsRemaining}t left): ${letters}`;
        hud.appendChild(peekRow);
      }
      if (im.bagRevealed && Array.isArray(im.revealedBagTiles)) {
        const bagRow = document.createElement('div');
        bagRow.className = 'muted-label';
        const summaryText = im.revealedBagTiles.length
          ? im.revealedBagTiles.map((t) => `${t.symbol}×${t.count}`).join(' · ')
          : 'Bag is empty';
        bagRow.textContent = `🔍 Bag X-Ray: ${summaryText}`;
        hud.appendChild(bagRow);
      }
      hud.classList.remove('hidden');
      return;
    }

    if (fam === 'FREE_FOR_ALL' && matchState.ffa) {
      const f = matchState.ffa;
      chips.appendChild(makeChip('⚡ Simultaneous Play', 'accent'));
      if (f.growingBoard) chips.appendChild(makeChip(`Growing Stage ${f.growingStageIndex + 1}`, 'gold'));
      if (f.swapCooldownMs > 0) {
        chips.appendChild(makeChip(`Swap CD: ${Math.ceil(f.swapCooldownMs / 1000)}s`, 'danger'));
      }
      row.appendChild(chips);
      hud.appendChild(row);
      hud.classList.remove('hidden');
      return;
    }

    if (fam === 'GROWING_BOARD' && matchState.growing) {
      const g = matchState.growing;
      chips.appendChild(makeChip(`Size ${g.currentSize}×${g.currentSize}`, 'accent'));
      if (g.nextThreshold != null) {
        if (g.nextRewardType === 'TILES') {
          chips.appendChild(makeChip(`Next: +${g.nextRefillTiles || 16} tiles @ ${g.nextThreshold} pts`, 'gold'));
        } else {
          chips.appendChild(makeChip(`Next: ↗ ${g.nextBoardSize}×${g.nextBoardSize} @ ${g.nextThreshold} pts`, 'gold'));
        }
      } else {
        chips.appendChild(makeChip('Max Board Reached!', 'gold'));
      }
      if (g.hardModeDecay) {
        const isChase = g.decayStyle === 'CHASE';
        const prefix = isChase ? 'Chase · ' : '';
        const timerLabel = g.decayGraceSeconds > 0
          ? `${prefix}⏸ ${g.decayGraceSeconds}s · ${g.decaySeconds}s`
          : `${prefix}⏱ ${g.decaySeconds}s`;
        chips.appendChild(makeChip(timerLabel, g.decayGraceSeconds <= 0 && g.decaySeconds <= 12 ? 'danger' : ''));
        if (isChase && g.decayedCenterSize > 0) {
          chips.appendChild(makeChip(`Center Void: ${g.decayedCenterSize}×${g.decayedCenterSize}`, 'danger'));
        }
      }
      row.appendChild(chips);
      if (g.variant === 'COOPERATIVE' && !mp?.isActive()) {
        const racksToggle = document.createElement('button');
        racksToggle.id = 'btn-gb-toggle-all-racks';
        racksToggle.type = 'button';
        racksToggle.className = g.showAllRacks ? 'btn btn-tonal btn-sm' : 'btn btn-ghost btn-sm';
        racksToggle.textContent = g.showAllRacks ? '✓ All Racks' : 'Show All Racks';
        racksToggle.addEventListener('click', () => dispatchAction({ type: 'TOGGLE_SHOW_ALL_RACKS' }));
        row.appendChild(racksToggle);
      }
      hud.appendChild(row);
      if (g.nextThreshold) {
        hud.appendChild(makeProgress((g.effectiveScore / Math.max(1, g.nextThreshold)) * 100));
      }
      if (g.variant === 'COOPERATIVE' && g.showAllRacks && Array.isArray(g.teammateRacks) && g.teammateRacks.length > 0) {
        const strip = document.createElement('div');
        strip.id = 'gb-teammate-racks-strip';
        strip.className = 'teammate-racks-strip';
        for (const tm of g.teammateRacks) {
          const tRow = document.createElement('div');
          tRow.className = 'teammate-rack-row';
          const lbl = document.createElement('strong');
          lbl.textContent = `${tm.displayName}:`;
          tRow.appendChild(lbl);
          for (const tile of tm.tiles || []) {
            const chip = document.createElement('span');
            chip.className = 'teammate-rack-tile';
            chip.textContent = tile.symbol;
            tRow.appendChild(chip);
          }
          strip.appendChild(tRow);
        }
        hud.appendChild(strip);
      }
      hud.classList.remove('hidden');
      return;
    }

    if (fam === 'CLEAR_BAG' && matchState.clearBag) {
      const c = matchState.clearBag;
      chips.appendChild(makeChip(`Remaining: ${c.tilesRemaining} (incl. rack)`, 'accent'));
      chips.appendChild(makeChip(`Swaps Left: ${c.swapsRemaining}`, 'gold'));
      chips.appendChild(makeChip(`Stars: ${'★'.repeat(c.stars) || '—'}`, 'gold'));
      row.appendChild(chips);
      hud.appendChild(row);
      hud.classList.remove('hidden');
      return;
    }

    if (fam === 'SPEED_BLITZ' && matchState.speedBlitz) {
      const sb = matchState.speedBlitz;
      chips.appendChild(makeChip(`⏱ ${formatClock(sb.remainingMillis)}`, sb.remainingMillis < 20000 ? 'danger' : 'accent'));
      chips.appendChild(makeChip(`Streak ${sb.currentStreak} (×${sb.streakMultiplier})`, 'gold'));
      chips.appendChild(makeChip(`Words: ${sb.wordsCount}`));
      if (sb.isPaused) chips.appendChild(makeChip('PAUSED', 'danger'));
      row.appendChild(chips);
      const pauseBtn = document.createElement('button');
      pauseBtn.type = 'button';
      pauseBtn.className = 'btn btn-ghost btn-sm';
      pauseBtn.textContent = sb.isPaused ? 'Resume' : 'Pause';
      pauseBtn.addEventListener('click', () => dispatchAction({ type: 'BLITZ_PAUSE' }));
      row.appendChild(pauseBtn);
      hud.appendChild(row);
      hud.appendChild(makeProgress((sb.remainingMillis / 120000) * 100, sb.remainingMillis < 20000));
      hud.classList.remove('hidden');
      return;
    }

    if (fam === 'DAILY_PUZZLE' && matchState.dailyPuzzle) {
      const dp = matchState.dailyPuzzle;
      chips.appendChild(makeChip(`★ ${dp.oneStar} · ★★ ${dp.twoStar} · ★★★ ${dp.threeStar}`, 'gold'));
      if (dp.revealed) chips.appendChild(makeChip(`Optimal: ${dp.optimalScore} pts`, 'accent'));
      row.appendChild(chips);
      hud.appendChild(row);
      hud.classList.remove('hidden');
      return;
    }

    if (fam === 'DAILY_BOARD_CLEAR' && matchState.boardClear) {
      const bc = matchState.boardClear;
      chips.appendChild(makeChip(`Score ${matchState.seats?.[0]?.score || 0}`, 'accent'));
      chips.appendChild(makeChip(`Tiles Left: ${bc.remainingTiles}`, bc.movesRemaining <= 2 ? 'danger' : 'gold'));
      row.appendChild(chips);
      hud.appendChild(row);
      hud.appendChild(makeProgress(bc.clearedPercent));
      hud.classList.remove('hidden');
      return;
    }

    if (fam === 'DAILY_BRIDGE' && matchState.bridge) {
      const br = matchState.bridge;
      chips.appendChild(makeChip(`North: ${br.northAnchorWord}`, 'accent'));
      chips.appendChild(makeChip(`South: ${br.southAnchorWord}`, 'gold'));
      chips.appendChild(makeChip(br.isConnected ? '✓ CONNECTED!' : `Plays: ${br.playsMade} · Swaps: ${br.swapsRemaining}`));
      row.appendChild(chips);
      hud.appendChild(row);
      hud.classList.remove('hidden');
      return;
    }

    if (fam === 'GRIDLOCK' && matchState.gridlock) {
      const gl = matchState.gridlock;
      chips.appendChild(makeChip(`Score ${gl.totalScore}`, 'accent'));
      chips.appendChild(makeChip(`★ ${gl.oneStar} · ★★ ${gl.twoStar} · ★★★ ${gl.threeStar}`, 'gold'));
      row.appendChild(chips);
      hud.appendChild(row);
      hud.classList.remove('hidden');
      return;
    }

    hud.classList.add('hidden');
  }

  function renderDraftMarket() {
    const banner = el('draft-market-banner');
    const sp = matchState.special;
    if (matchState.modeFamily !== 'SPECIAL' || !sp || sp.kind !== 'DRAFT' || !sp.awaitingDraftPick || matchState.status !== 'IN_PROGRESS') {
      banner.classList.add('hidden');
      return;
    }
    const isMyDraft = sp.pendingDraftSeatIndex === localSeatIndex() && !matchState.seats[sp.pendingDraftSeatIndex]?.kind?.includes('AI');
    banner.textContent = '';

    const head = document.createElement('div');
    head.className = 'hud-row';
    const title = document.createElement('span');
    const drafter = matchState.seats[sp.pendingDraftSeatIndex]?.displayName || 'Player';
    title.textContent = isMyDraft
      ? `Open Draft Market — pick ${sp.pendingDraftCount} tile(s) for your rack:`
      : `Waiting for ${drafter} to draft ${sp.pendingDraftCount} tile(s)…`;
    head.appendChild(title);

    if (isMyDraft) {
      const autoBtn = document.createElement('button');
      autoBtn.type = 'button';
      autoBtn.className = 'btn btn-ghost btn-sm';
      autoBtn.textContent = 'Auto-Pick';
      autoBtn.addEventListener('click', () => dispatchAction({ type: 'DRAFT_AUTO' }));
      head.appendChild(autoBtn);
    }
    banner.appendChild(head);

    const tilesRow = document.createElement('div');
    tilesRow.className = 'draft-market-tiles';
    for (const tile of sp.marketTiles) {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'draft-tile-btn';
      btn.disabled = !isMyDraft;
      const ltr = document.createElement('span');
      ltr.className = 'tile-letter';
      ltr.textContent = tile.isBlank ? '?' : tile.symbol;
      const pts = document.createElement('span');
      pts.className = 'tile-points';
      pts.textContent = String(tile.points);
      btn.appendChild(ltr);
      btn.appendChild(pts);
      btn.addEventListener('click', () => dispatchAction({ type: 'DRAFT_PICK', tileId: tile.id }));
      tilesRow.appendChild(btn);
    }
    banner.appendChild(tilesRow);
    banner.classList.remove('hidden');
  }

  function renderItemTray() {
    const tray = el('item-tray');
    if (matchState.modeFamily !== 'ITEM_MODE' || !matchState.itemMode || matchState.status !== 'IN_PROGRESS') {
      tray.classList.add('hidden');
      return;
    }
    const im = matchState.itemMode;
    tray.textContent = '';

    const head = document.createElement('div');
    head.className = 'hud-row';
    const lbl = document.createElement('span');
    lbl.className = 'muted-label';
    lbl.textContent = im.inventory.length
      ? `Held Tactical Items (${im.inventory.length}) — click to activate:`
      : 'No items held yet — play over ✦ squares on the board to collect items!';
    head.appendChild(lbl);
    tray.appendChild(head);

    if (im.inventory.length) {
      const cards = document.createElement('div');
      cards.className = 'item-tray-cards';
      for (const item of im.inventory) {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = `item-card-btn rarity-${item.rarity}`;
        btn.disabled = !(im.canUseItemThisTurn && item.canUse && canHumanAct());
        btn.title = itemDescription(item);

        const g = document.createElement('span');
        g.className = 'item-glyph';
        g.textContent = item.glyph || '✦';
        const n = document.createElement('span');
        n.textContent = itemDisplayName(item);

        btn.appendChild(g);
        btn.appendChild(n);
        btn.addEventListener('click', () => handleUseItemClick(item));
        cards.appendChild(btn);
      }
      tray.appendChild(cards);
    }

    tray.classList.remove('hidden');
  }

  function handleUseItemClick(item) {
    if (!canHumanAct()) return;
    if (item.targetKind === 'NONE') {
      dispatchAction({ type: 'USE_ITEM', instanceId: item.instanceId, targetKind: 'NONE' });
      return;
    }
    openItemTargetModal(item);
  }

  function openItemTargetModal(item) {
    el('item-target-title').textContent = `${item.glyph || '✦'} ${itemDisplayName(item)}`;
    const body = el('item-target-body');
    body.textContent = '';

    const desc = document.createElement('p');
    desc.className = 'muted';
    desc.style.margin = '0 0 12px';
    desc.textContent = itemDescription(item);
    body.appendChild(desc);

    const list = document.createElement('div');
    list.className = 'target-list';
    const closeAndUse = (extra) => {
      closeModal('modal-item-target');
      dispatchAction({ type: 'USE_ITEM', instanceId: item.instanceId, targetKind: item.targetKind, ...extra });
    };

    const mySeat = localSeatIndex();
    const im = matchState.itemMode;

    switch (item.targetKind) {
      case 'OPPONENT_SEAT':
      case 'ANY_SEAT': {
        const seats = matchState.seats.filter((s) => item.targetKind === 'ANY_SEAT' || s.seatIndex !== mySeat);
        for (const s of seats) {
          const b = document.createElement('button');
          b.type = 'button';
          b.className = 'btn';
          b.textContent = `${s.displayName} (${s.score} pts · ${s.rackCount} tiles)`;
          b.addEventListener('click', () => closeAndUse({ targetSeat: s.seatIndex }));
          list.appendChild(b);
        }
        break;
      }
      case 'LETTER_TO_BAN': {
        const grid = document.createElement('div');
        grid.className = 'blank-grid';
        grid.style.padding = '0';
        for (const sym of matchState.blankChoices) {
          const b = document.createElement('button');
          b.type = 'button';
          b.className = 'blank-choice-btn';
          b.textContent = sym;
          b.addEventListener('click', () => closeAndUse({ targetLetter: sym }));
          grid.appendChild(b);
        }
        body.appendChild(grid);
        openModal('modal-item-target');
        return;
      }
      case 'BANNED_LETTER_TO_UNBAN': {
        for (const ban of im.bannedLetters || []) {
          const b = document.createElement('button');
          b.type = 'button';
          b.className = 'btn';
          b.textContent = `Unban "${ban.letter}" (${ban.turns}t left)`;
          b.addEventListener('click', () => closeAndUse({ targetLetter: ban.letter }));
          list.appendChild(b);
        }
        break;
      }
      case 'RACK_TILE': {
        for (const tile of matchState.rack) {
          const b = document.createElement('button');
          b.type = 'button';
          b.className = 'btn';
          b.textContent = `${tile.isBlank ? '?' : tile.symbol} (${tile.points} pts)`;
          b.addEventListener('click', () => closeAndUse({ targetTileId: tile.id }));
          list.appendChild(b);
        }
        break;
      }
      case 'RACK_TILES_MULTI': {
        const picked = new Set();
        const row = document.createElement('div');
        row.className = 'hook-grid';
        for (const tile of matchState.rack) {
          const b = document.createElement('button');
          b.type = 'button';
          b.className = 'hook-letter-btn';
          b.textContent = tile.isBlank ? '?' : tile.symbol;
          b.addEventListener('click', () => {
            if (picked.has(tile.id)) picked.delete(tile.id);
            else picked.add(tile.id);
            b.classList.toggle('picked', picked.has(tile.id));
            confirmBtn.disabled = picked.size === 0;
          });
          row.appendChild(b);
        }
        list.appendChild(row);
        const confirmBtn = document.createElement('button');
        confirmBtn.type = 'button';
        confirmBtn.className = 'btn btn-primary';
        confirmBtn.disabled = true;
        confirmBtn.textContent = 'Confirm Selected Tiles';
        confirmBtn.addEventListener('click', () => closeAndUse({ targetTileIds: Array.from(picked) }));
        list.appendChild(confirmBtn);
        break;
      }
      case 'VOWEL_OR_CONSONANT': {
        const vBtn = document.createElement('button');
        vBtn.type = 'button';
        vBtn.className = 'btn btn-primary';
        vBtn.textContent = 'Draw Vowels (A, E, I, O, U)';
        vBtn.addEventListener('click', () => closeAndUse({ wantVowels: true }));
        const cBtn = document.createElement('button');
        cBtn.type = 'button';
        cBtn.className = 'btn';
        cBtn.textContent = 'Draw Consonants';
        cBtn.addEventListener('click', () => closeAndUse({ wantVowels: false }));
        list.appendChild(vBtn);
        list.appendChild(cBtn);
        break;
      }
      case 'HOTSPOT_COORD': {
        const coords = (im.validHotspotCoords || []).slice(0, 20);
        for (const c of coords) {
          const b = document.createElement('button');
          b.type = 'button';
          b.className = 'btn btn-sm';
          b.textContent = `Place Hotspot at (${c.x + 1}, ${c.y + 1})`;
          b.addEventListener('click', () => closeAndUse({ x: c.x, y: c.y }));
          list.appendChild(b);
        }
        break;
      }
      case 'CAGED_COORD': {
        for (const c of im.cagedCoords || []) {
          const b = document.createElement('button');
          b.type = 'button';
          b.className = 'btn btn-sm';
          b.textContent = `Uncage (${c.x + 1}, ${c.y + 1})`;
          b.addEventListener('click', () => closeAndUse({ x: c.x, y: c.y }));
          list.appendChild(b);
        }
        break;
      }
      case 'BOARD_WORD': {
        for (const w of im.zappableWords || []) {
          const b = document.createElement('button');
          b.type = 'button';
          b.className = 'btn';
          b.textContent = `Zap "${w.word}" (${w.horizontal ? 'Across' : 'Down'})`;
          b.addEventListener('click', () => closeAndUse({ coords: w.coords }));
          list.appendChild(b);
        }
        break;
      }
    }

    if (!list.childNodes.length) {
      const empty = document.createElement('p');
      empty.className = 'muted';
      empty.textContent = 'No valid targets available right now.';
      list.appendChild(empty);
    }
    body.appendChild(list);
    openModal('modal-item-target');
  }

  // ---- First-game lesson ----
  // A new player's first game against the computer shows one tip at a time above the board. It never blocks the
  // game, and Skip, or simply playing on, ends it for good.
  const LESSON_STEPS = [
    'Tap a tile on your rack, then a square on the board. The first word has to cover the marked square in the middle.',
    'Spell a word of two letters or more in one line, then press Play. Need an idea? Press 💡.',
    'Your next word has to connect to the tiles on the board, and each new word it makes has to be in the dictionary.',
    'Colored squares multiply a letter (2L, 3L) or the whole word (2W, 3W). No word to play? Press ⇄ to swap tiles. The most points wins!'
  ];
  let lessonMatchId = null;
  let lessonHeight = 0; // The tallest tip so far in this game

  function hasSeenLesson() {
    try {
      return Boolean(localStorage.getItem(STORAGE_FIRST_LESSON));
    } catch {
      return true; // It couldn't be remembered, so it would come back in every game
    }
  }

  function endLesson() {
    lessonMatchId = null;
    try {
      localStorage.setItem(STORAGE_FIRST_LESSON, 'done');
    } catch {}
    el('lesson-card')?.classList.add('hidden');
  }

  function hasPlayedBefore() {
    return browserStats.games > 0 || journalHasProgress(savedActiveMatch) || Object.keys(dailyProgressByDate).length > 0;
  }

  /** Called with each new match, before it is saved. */
  function maybeStartLesson() {
    lessonMatchId = null;
    if (hasSeenLesson()) return;
    if (hasPlayedBefore()) {
      endLesson();
      return;
    }
    const seats = matchState.seats || [];
    const isFirstSoloGame = matchState.modeFamily === 'STANDARD' && !(mp && mp.isActive()) &&
      seats.filter((s) => s.kind === 'HUMAN').length === 1 && seats.length > 1 &&
      matchState.challengePolicy === 'NONE' && matchState.board.startZone.length > 0;
    if (isFirstSoloGame) {
      lessonMatchId = matchState.matchId;
      lessonHeight = 0;
    }
  }

  function renderLesson() {
    const card = el('lesson-card');
    if (!card) return;
    const isOn = lessonMatchId !== null && matchState.matchId === lessonMatchId;
    if (!isOn) {
      card.classList.add('hidden');
      return;
    }
    const myTurns = (matchState.history || []).filter((h) => h.seatIndex === localSeatIndex()).length;
    if (matchState.status !== 'IN_PROGRESS' || myTurns > 2) {
      endLesson();
      return;
    }
    const step = myTurns > 0 ? myTurns + 1 : (draftPlacements.length ? 1 : 0);
    const isLast = step === LESSON_STEPS.length - 1;
    el('lesson-step').textContent = `Tip ${step + 1} of ${LESSON_STEPS.length}`;
    // Written only when it changes, so a screen reader says each tip once.
    if (englishText(el('lesson-text')) !== LESSON_STEPS[step]) el('lesson-text').textContent = LESSON_STEPS[step];
    el('btn-lesson-skip').textContent = isLast ? 'Got it' : 'Skip';
    el('btn-lesson-skip').setAttribute('aria-label', isLast ? 'Got it, close the lesson' : 'Skip the lesson');
    card.classList.remove('hidden');
    // On a phone there is room for the tip or the message line. From the second tile on, the points matter more.
    card.classList.toggle('gives-way', draftPlacements.length > 1);
    lessonHeight = Math.max(lessonHeight, card.offsetHeight || 0);
  }

  function renderBanners() {
    renderLesson();
    const shiftyBanner = el('shifty-banner');
    if (matchState.shiftyEnabled && matchState.pendingShift && matchState.status === 'IN_PROGRESS') {
      const s = matchState.pendingShift;
      const where = s.kind === 'RING'
        ? `Ring (${s.ringSize}×${s.ringSize})`
        : `${s.axis === 'HORIZONTAL' ? 'Row' : 'Column'} ${s.index + 1}`;
      const dir = s.direction.toLowerCase().replace('_', '');
      const turns = s.turnsUntil === 1 ? 'after this turn' : `in ${s.turnsUntil} turns`;
      shiftyBanner.textContent = `Shifty Board: ${where} shifts ${dir} ${turns}.`;
      shiftyBanner.classList.remove('hidden');
    } else {
      shiftyBanner.classList.add('hidden');
    }

    const overBanner = el('gameover-banner');
    if (matchState.status === 'FINISHED') {
      recordFinishedMatchStats(matchState);
      overBanner.textContent = '';
      const msg = document.createElement('span');
      const eligibleSeats = matchState.seats.filter((s) => !s.resigned);
      const rankingSeats = eligibleSeats.length > 0 ? eligibleSeats : matchState.seats;
      const sorted = [...rankingSeats].sort((a, b) => b.score - a.score);
      const leader = sorted[0];
      const tied = sorted.length > 1 && sorted[0].score === sorted[1].score;
      const isCoop = coopResult(matchState) !== null;
      const headline = matchState.seats.length === 1 || isCoop
        ? `Final Score: ${isCoop ? matchState.seats.reduce((sum, s) => sum + s.score, 0) : leader.score} pts`
        : tied
          ? `Draw (${leader.score} pts)`
          : `${leader.displayName} wins (${leader.score} pts)`;
      msg.textContent = `Finished — ${headline}. ${matchState.endReason || ''}`.trim();

      const btnBox = document.createElement('div');
      btnBox.className = 'gameover-actions';

      if (matchState.modeFamily === 'DAILY_PUZZLE' && !matchState.dailyPuzzle?.revealed) {
        const revBtn = document.createElement('button');
        revBtn.type = 'button';
        revBtn.className = 'btn btn-ghost btn-sm';
        revBtn.textContent = 'Show Optimal';
        revBtn.addEventListener('click', () => dispatchAction({ type: 'PUZZLE_REVEAL' }));
        btnBox.appendChild(revBtn);
      }

      const hostsRoom = isRoomMatch() && mp.isHost();
      if (hostsRoom || !isRoomMatch()) {
        const rematchBtn = document.createElement('button');
        rematchBtn.type = 'button';
        rematchBtn.className = 'btn btn-primary btn-sm';
        rematchBtn.textContent = hostsRoom ? 'Rematch Room' : 'Play Again';
        rematchBtn.addEventListener('click', () => {
          if (hostsRoom) {
            mp.startMatch().catch((err) => setCommentary('Multiplayer', err.message));
          } else {
            startModeSession({ ...(activeMatchConfig || lastMatchConfig), customDictFile: activeCustomDictFile });
          }
        });
        btnBox.appendChild(rematchBtn);
      }

      if (isRoomMatch()) {
        const lobbyBtn = document.createElement('button');
        lobbyBtn.type = 'button';
        lobbyBtn.className = 'btn btn-tonal btn-sm';
        lobbyBtn.dataset.roomLobby = 'open';
        lobbyBtn.textContent = isLiveMultiplayerHost() ? 'Back to Lobby' : 'Room Lobby';
        lobbyBtn.addEventListener('click', () => {
          if (isLiveMultiplayerHost()) mp.returnToLobby();
          else openRoomLobby();
        });
        btnBox.appendChild(lobbyBtn);
      }

      if (isReplayExportableMode(matchState.modeFamily) && !isMultiplayerGuest()) {
        const exportBtn = document.createElement('button');
        exportBtn.type = 'button';
        exportBtn.className = 'btn btn-outlined btn-sm';
        exportBtn.dataset.exportReplay = 'html';
        exportBtn.textContent = 'Export Replay';
        exportBtn.addEventListener('click', () => exportCurrentMatchReplay('html'));
        btnBox.appendChild(exportBtn);
      }

      overBanner.appendChild(msg);
      overBanner.appendChild(btnBox);
      overBanner.classList.remove('hidden');
    } else {
      overBanner.classList.add('hidden');
    }
  }

  function isInShiftHighlight(x, y) {
    const s = matchState?.pendingShift;
    if (!s) return false;
    if (s.kind === 'RING') {
      const maxX = s.ringMinX + s.ringSize - 1;
      const maxY = s.ringMinY + s.ringSize - 1;
      const onH = (y === s.ringMinY || y === maxY) && x >= s.ringMinX && x <= maxX;
      const onV = (x === s.ringMinX || x === maxX) && y >= s.ringMinY && y <= maxY;
      return onH || onV;
    }
    return s.axis === 'HORIZONTAL' ? y === s.index : x === s.index;
  }

  function renderBoardCoordinates(width, height) {
    const colEl = el('board-col-headers');
    const rowEl = el('board-row-headers');
    if (!colEl || !rowEl) return;
    const show = Boolean(displayPrefs.showCoords) && width > 0 && height > 0;
    colEl.classList.toggle('hidden', !show);
    rowEl.classList.toggle('hidden', !show);
    if (!show) return;

    colEl.style.setProperty('--cols', String(width));
    rowEl.style.setProperty('--rows', String(height));
    colEl.textContent = '';
    rowEl.textContent = '';

    for (let x = 0; x < width; x++) {
      const span = document.createElement('span');
      span.className = 'coord-label';
      span.textContent = String.fromCharCode(65 + (x % 26));
      colEl.appendChild(span);
    }
    for (let y = 0; y < height; y++) {
      const span = document.createElement('span');
      span.className = 'coord-label';
      span.textContent = String(y + 1);
      rowEl.appendChild(span);
    }
  }

  // ---- Board window: pan and zoom ----
  // The board sits in a window of its own (#board-viewport). At zoom 1 the whole board shows; zooming in makes the
  // board larger than its window, which then scrolls. The rack and the buttons keep their place.
  const MAX_BOARD_CELL_PX = 72;
  // Below this a square is too small to hit with a finger, so a large board opens zoomed in on the play.
  const MIN_TOUCH_CELL_PX = 24;
  const BOARD_ZOOM_STEP = 1.4;
  let boardZoom = 1;
  let boardFitWidth = 0;
  let boardViewMatch = null;
  let boardViewCols = 0;
  let boardViewTurn = null;
  let boardCursorKey = '';

  /** Phones and small windows, where the board shares one column with the rack. Same query as in styles.css. */
  function isCompactMatch() {
    return Boolean(window.matchMedia?.('(max-width: 960px) and (min-height: 501px), (max-width: 600px)')?.matches);
  }

  function isShortWindow() {
    return Boolean(window.matchMedia?.('(max-height: 500px)')?.matches);
  }

  /** How tall the board window can be with everything above it and the rack below it still on screen. */
  function boardRoomHeight() {
    const outerHeight = (node) => (node && node.offsetParent !== null ? node.offsetHeight || 0 : 0);
    const topbar = document.querySelector('.match-topbar');
    const chrome = 14; // The board frame's border and padding
    if (!isCompactMatch()) return window.innerHeight - outerHeight(topbar) - chrome - 32;
    const around = [el('scoreboard'), document.querySelector('.match-banners'), el('item-tray')]
      .map(outerHeight)
      .filter((h) => h > 0);
    // The message line counts as one line and the swap bar as absent: both come and go while a player places
    // tiles, and the board must not jump under their finger.
    const dock = outerHeight(el('rack-dock')) - outerHeight(el('swap-banner'));
    // In the first game a tip stands there instead. Its tallest one counts, for the same reason.
    const previewLine = Math.max(40, lessonMatchId !== null ? lessonHeight : 0);
    const gaps = 6 * (around.length + 4);
    return window.innerHeight - outerHeight(topbar) - around.reduce((sum, h) => sum + h, 0) - chrome - previewLine - dock - gaps;
  }

  function maxBoardZoom(cols) {
    return boardFitWidth && cols ? Math.max(1, (MAX_BOARD_CELL_PX * cols) / boardFitWidth) : 1;
  }

  /** Sizes the board window for this screen and board. Safe to call often: it only writes what changed. */
  function layoutBoardView() {
    const view = el('board-viewport');
    const shell = el('board-coord-shell');
    const b = matchState?.board;
    if (!view?.getBoundingClientRect || !shell || !b?.width || !b?.height || activeScreen !== 'match') return;
    if (shell.classList.contains('hidden')) return;
    const room = view.offsetWidth; // Not clientWidth, which shrinks when the zoomed board gets scrollbars
    if (!room) return;
    const limitHeight = isCompactMatch() || isShortWindow();
    const roomHeight = limitHeight ? Math.max(Math.min(room, 200), Math.floor(boardRoomHeight())) : Infinity;
    const fitWidth = Math.min(room, Math.floor((roomHeight * b.width) / b.height));

    const match = matchState.matchId || '';
    const isNewBoard = match !== boardViewMatch || b.width !== boardViewCols;
    const resized = Math.abs(fitWidth - boardFitWidth) > 1;
    if (isNewBoard) {
      const cell = fitWidth / b.width;
      const isTiny = limitHeight && cell < MIN_TOUCH_CELL_PX * 0.75;
      // A Growing Board that grows keeps the size of its squares for a player who had zoomed in.
      const kept = match === boardViewMatch && boardZoom > 1.001 ? (boardFitWidth * boardZoom) / boardViewCols : 0;
      boardZoom = Math.max(kept, isTiny ? MIN_TOUCH_CELL_PX : 0, cell) / cell;
      boardViewMatch = match;
      boardViewCols = b.width;
    }
    boardFitWidth = fitWidth;
    boardZoom = Math.min(Math.max(1, boardZoom), maxBoardZoom(b.width));
    // Height of the window: the whole board at zoom 1, and all the room there is once it is larger than that.
    const wholeBoard = Math.ceil((fitWidth * b.height) / b.width);
    // The spare pixel keeps scrollbars away from the whole board. Zoomed in, it would push the rack down by one.
    view.style.maxHeight = `${boardZoom > 1 && limitHeight ? Math.max(wholeBoard, Math.min(roomHeight, room)) : wholeBoard + 1}px`;
    applyBoardZoom();
    if (isNewBoard || resized) centerBoardOnPlay();
  }

  function applyBoardZoom() {
    const view = el('board-viewport');
    const shell = el('board-coord-shell');
    if (!view || !shell || !boardFitWidth) return;
    const zoomed = boardZoom > 1.001;
    shell.style.width = zoomed || boardFitWidth < view.offsetWidth ? `${Math.round(boardFitWidth * boardZoom)}px` : '';
    view.classList.toggle('is-zoomed', zoomed);
    const cols = matchState?.board?.width;
    if (el('btn-zoom-out')) el('btn-zoom-out').disabled = !zoomed;
    if (el('btn-zoom-in')) el('btn-zoom-in').disabled = boardZoom >= maxBoardZoom(cols) - 0.001;
  }

  /** Zooms to [next] and keeps the point of the board under ([clientX], [clientY]) where it is. */
  function setBoardZoom(next, clientX, clientY) {
    const view = el('board-viewport');
    const shell = el('board-coord-shell');
    if (!view?.getBoundingClientRect || !shell || !boardFitWidth) return;
    const box = view.getBoundingClientRect();
    const px = clientX ?? box.left + box.width / 2;
    const py = clientY ?? box.top + box.height / 2;
    const was = shell.getBoundingClientRect();
    const fx = was.width ? (px - was.left) / was.width : 0.5;
    const fy = was.height ? (py - was.top) / was.height : 0.5;
    boardZoom = Math.min(Math.max(1, next), maxBoardZoom(matchState?.board?.width));
    applyBoardZoom();
    layoutBoardView();
    const now = shell.getBoundingClientRect();
    view.scrollLeft += now.left + fx * now.width - px;
    view.scrollTop += now.top + fy * now.height - py;
  }

  function boardCellAt(x, y) {
    const cols = matchState?.board?.width || 0;
    return el('board-grid')?.children?.[y * cols + x] || null;
  }

  /** Scrolls the board window, never the page, so that the squares from (x0, y0) to (x1, y1) are in view. */
  function revealSquares(x0, y0, x1, y1, center = false) {
    const view = el('board-viewport');
    const first = boardCellAt(x0, y0);
    const last = boardCellAt(x1, y1);
    if (!view?.getBoundingClientRect || !first?.getBoundingClientRect || !last?.getBoundingClientRect) return;
    const box = view.getBoundingClientRect();
    const a = first.getBoundingClientRect();
    const b = last.getBoundingClientRect();
    const shift = (from, to, start, end) => {
      if (center || to - from > end - start) return (from + to) / 2 - (start + end) / 2;
      const margin = Math.min(to - from, (end - start) / 4);
      if (from - margin < start) return from - margin - start;
      if (to + margin > end) return to + margin - end;
      return 0;
    };
    view.scrollLeft += shift(a.left, b.right, box.left, box.right);
    view.scrollTop += shift(a.top, b.bottom, box.top, box.bottom);
  }

  function revealTiles(tiles, center) {
    if (!tiles?.length) return false;
    const xs = tiles.map((t) => t.x);
    const ys = tiles.map((t) => t.y);
    revealSquares(Math.min(...xs), Math.min(...ys), Math.max(...xs), Math.max(...ys), center);
    return true;
  }

  function centerBoardOnPlay() {
    const b = matchState?.board;
    if (!b || boardZoom <= 1.001) return;
    if (cursor) revealSquares(cursor.x, cursor.y, cursor.x, cursor.y, true);
    else if (!revealTiles(b.tiles.filter((t) => t.isLastTurn), true) && !revealTiles(b.startZone, true)) {
      const x = Math.floor(b.width / 2);
      const y = Math.floor(b.height / 2);
      revealSquares(x, y, x, y, true);
    }
  }

  /** After someone plays, a zoomed-in board moves to the new word, unless this player is placing tiles. */
  function followLastPlay() {
    const turn = `${matchState?.matchId}|${matchState?.turnNumber}`;
    if (turn === boardViewTurn) return;
    boardViewTurn = turn;
    if (boardZoom > 1.001 && !draftPlacements.length) revealTiles(matchState.board.tiles.filter((t) => t.isLastTurn), false);
  }

  function bindBoardZoom() {
    el('btn-zoom-in')?.addEventListener('click', () => setBoardZoom(boardZoom * BOARD_ZOOM_STEP));
    el('btn-zoom-out')?.addEventListener('click', () => setBoardZoom(boardZoom / BOARD_ZOOM_STEP));
    const view = el('board-viewport');
    if (!view) return;

    // Two fingers zoom, and the point between them follows the hand. One finger scrolls the window natively.
    let pinch = null;
    let pinchFrame = null;
    const spread = (touches) => {
      const [a, b] = touches;
      return {
        distance: Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY),
        x: (a.clientX + b.clientX) / 2,
        y: (a.clientY + b.clientY) / 2
      };
    };
    view.addEventListener('touchstart', (ev) => {
      if (ev.touches.length !== 2) return;
      const { distance, x, y } = spread(ev.touches);
      pinch = distance > 0 ? { distance, zoom: boardZoom, x, y } : null;
      if (ev.cancelable) ev.preventDefault();
    }, { passive: false });
    view.addEventListener('touchmove', (ev) => {
      if (!pinch || ev.touches.length !== 2) return;
      if (ev.cancelable) ev.preventDefault();
      pinch.next = spread(ev.touches);
      if (pinchFrame) return;
      // A large board is slow to lay out, so at most once per frame.
      pinchFrame = window.requestAnimationFrame(() => {
        pinchFrame = null;
        if (!pinch?.next) return;
        const { distance, x, y } = pinch.next;
        view.scrollLeft -= x - pinch.x;
        view.scrollTop -= y - pinch.y;
        pinch.x = x;
        pinch.y = y;
        setBoardZoom((pinch.zoom * distance) / pinch.distance, x, y);
      });
    }, { passive: false });
    const endPinch = (ev) => { if (ev.touches.length < 2) pinch = null; };
    view.addEventListener('touchend', endPinch);
    view.addEventListener('touchcancel', endPinch);

    // A trackpad pinch arrives as a wheel event with Ctrl, like Ctrl and the mouse wheel.
    view.addEventListener('wheel', (ev) => {
      if (!ev.ctrlKey) return;
      ev.preventDefault();
      setBoardZoom(boardZoom * Math.exp(-Math.max(-60, Math.min(60, ev.deltaY)) / 100), ev.clientX, ev.clientY);
    }, { passive: false });

    window.addEventListener?.('resize', () => layoutBoardView());
  }

  function renderBoard() {
    const grid = el('board-grid');
    const b = matchState.board;
    const activeEl = document.activeElement;
    const boardHadFocus = Boolean(
      activeEl && activeEl.classList && activeEl.classList.contains('cell') &&
      activeEl.parentNode === grid
    );
    // Emptying the grid would also send its window back to the top left corner.
    const view = el('board-viewport');
    const scrolled = { left: view?.scrollLeft || 0, top: view?.scrollTop || 0 };
    const cursorKey = cursor ? `${cursor.x},${cursor.y}` : '';
    grid.style.setProperty('--cols', String(b.width));
    grid.style.setProperty('--rows', String(b.height));
    grid.textContent = '';
    renderBoardCoordinates(b.width, b.height);

    const focusX = cursor ? cursor.x : Math.floor(b.width / 2);
    const focusY = cursor ? cursor.y : Math.floor(b.height / 2);
    let cellToFocus = null;

    const startSet = new Set(b.startZone.map((c) => `${c.x},${c.y}`));
    const bonusMap = new Map(b.bonuses.map((bn) => [`${bn.x},${bn.y}`, bn]));
    const placedMap = new Map(b.tiles.map((t) => [`${t.x},${t.y}`, t]));
    const ghostMap = new Map((b.ghostTiles || []).map((t) => [`${t.x},${t.y}`, t]));
    const draftMap = new Map(draftPlacements.map((d) => [`${d.x},${d.y}`, d]));
    const rackMap = new Map(matchState.rack.map((t) => [t.id, t]));
    const peelSet = new Set(peelSelectedCoords.map((c) => `${c.x},${c.y}`));

    const territoryMap = new Map((matchState.special?.territory || []).map((t) => [`${t.x},${t.y}`, t.owner]));
    const bombMap = new Map((matchState.special?.bombs || []).map((bm) => [`${bm.x},${bm.y}`, bm.fuse]));
    const blastSet = new Set((matchState.special?.lastBlastCoords || []).map((c) => `${c.x},${c.y}`));
    const crownSet = new Set((matchState.special?.crownZone || []).map((c) => `${c.x},${c.y}`));
    const itemDropSet = new Set((matchState.itemMode?.itemDropCoords || []).map((c) => `${c.x},${c.y}`));
    const stackedSet = new Set((matchState.itemMode?.stackedCoords || []).map((c) => `${c.x},${c.y}`));
    const cagedSet = new Set((matchState.itemMode?.cagedCoords || []).map((c) => `${c.x},${c.y}`));
    const northSet = new Set((matchState.bridge?.northCoords || []).map((c) => `${c.x},${c.y}`));
    const southSet = new Set((matchState.bridge?.southCoords || []).map((c) => `${c.x},${c.y}`));
    const dangerRingSet = new Set((matchState.growing?.dangerRingCoords || []).map((c) => `${c.x},${c.y}`));

    for (let y = 0; y < b.height; y++) {
      for (let x = 0; x < b.width; x++) {
        const key = `${x},${y}`;
        const cell = document.createElement('div');
        cell.className = 'cell';
        cell.setAttribute('role', 'gridcell');
        const isRoving = x === focusX && y === focusY;
        cell.setAttribute('tabindex', isRoving ? '0' : '-1');
        if (isRoving) cellToFocus = cell;
        cell.dataset.x = String(x);
        cell.dataset.y = String(y);

        const bonus = bonusMap.get(key);
        const ariaParts = [`${String.fromCharCode(65 + (x % 26))}${y + 1}`];
        if (bonus) {
          cell.classList.add(`bonus-${bonus.type}`);
          ariaParts.push(bonus.type.replace(/_/g, ' ').toLowerCase());
        }
        if (startSet.has(key)) {
          cell.classList.add('is-start');
          ariaParts.push('start zone');
        }
        if (isInShiftHighlight(x, y)) {
          cell.classList.add('shift-highlight');
          ariaParts.push('scheduled shift');
        }
        if (territoryMap.has(key)) {
          const owner = territoryMap.get(key);
          cell.classList.add(`territory-${owner % 4}`);
          const ownerName = matchState.seats?.[owner]?.displayName || `Player ${owner + 1}`;
          ariaParts.push(`territory ${ownerName}`);
        }
        if (crownSet.has(key)) {
          cell.classList.add('crown-zone');
          ariaParts.push('crown zone');
        }
        if (itemDropSet.has(key)) {
          cell.classList.add('item-drop');
          ariaParts.push('item drop');
        }
        if (blastSet.has(key)) {
          cell.classList.add('blast-crater');
          ariaParts.push('blast crater');
        }
        if (northSet.has(key)) {
          cell.classList.add('bridge-north');
          ariaParts.push('north anchor');
        }
        if (southSet.has(key)) {
          cell.classList.add('bridge-south');
          ariaParts.push('south anchor');
        }
        if (dangerRingSet.has(key)) {
          cell.classList.add('decay-danger');
          ariaParts.push('decay danger');
        }

        const placed = placedMap.get(key);
        const draft = draftMap.get(key);
        const ghost = ghostMap.get(key);

        if (draft) {
          cell.classList.add('has-tile');
          const tileObj = rackMap.get(draft.tileId);
          const sym = tileObj?.isBlank ? (draft.blank || '?') : (tileObj?.symbol || '');
          const pts = tileObj?.points ?? 0;
          ariaParts.push(`draft tile ${sym} (${pts} pts)`);
          const tileNode = createBoardTileNode(sym, pts, Boolean(tileObj?.isBlank), true, false);
          tileNode.draggable = true;
          tileNode.addEventListener('dragstart', (ev) => {
            ev.dataTransfer.setData('text/plain', JSON.stringify({ from: 'board', x, y, tileId: draft.tileId }));
          });
          cell.appendChild(tileNode);
        } else if (placed) {
          cell.classList.add('has-tile');
          ariaParts.push(`tile ${placed.symbol}${placed.isBlank ? ' blank' : ''} (${placed.points} pts)`);
          const tileNode = createBoardTileNode(placed.symbol, placed.points, placed.isBlank, false, placed.isLastTurn);
          if (peelSet.has(key)) {
            tileNode.classList.add('is-peel-selected');
            ariaParts.push('selected for peel');
          }
          if (placed.takenBlank) {
            tileNode.classList.add('is-taken-blank');
            ariaParts.push('put in place of a blank');
          } else if (letterForBlank(placed)) {
            tileNode.classList.add('is-stealable');
            ariaParts.push('blank you can take');
          }
          if (stackedSet.has(key)) {
            tileNode.classList.add('is-stacked');
            ariaParts.push('stacked');
          }
          if (cagedSet.has(key)) {
            tileNode.classList.add('is-caged');
            ariaParts.push('caged');
          }
          cell.appendChild(tileNode);
        } else if (ghost) {
          cell.classList.add('has-tile');
          ariaParts.push(`ghost tile ${ghost.symbol}`);
          const ghostNode = createBoardTileNode(ghost.symbol, ghost.points, ghost.isBlank, false, false);
          ghostNode.classList.add('is-ghost');
          cell.appendChild(ghostNode);
        } else {
          if (cursor && cursor.x === x && cursor.y === y) {
            cell.classList.add('cursor-active');
            const arrow = document.createElement('span');
            arrow.className = 'cursor-arrow';
            arrow.textContent = cursor.dir === 'H' ? '→' : '↓';
            cell.appendChild(arrow);
          } else if (bonus) {
            const lbl = document.createElement('span');
            lbl.className = 'cell-bonus-label';
            lbl.textContent = bonus.code;
            cell.appendChild(lbl);
          } else if (startSet.has(key)) {
            const lbl = document.createElement('span');
            lbl.className = 'cell-bonus-label';
            lbl.textContent = '◎';
            cell.appendChild(lbl);
          }
        }

        // Non-color-only corner badges for special modes (visible over placed tiles too)
        if (northSet.has(key)) {
          const nb = document.createElement('span');
          nb.className = 'cell-mode-badge bridge-n';
          nb.setAttribute('aria-hidden', 'true');
          nb.textContent = 'N';
          cell.appendChild(nb);
        } else if (southSet.has(key)) {
          const sb = document.createElement('span');
          sb.className = 'cell-mode-badge bridge-s';
          sb.setAttribute('aria-hidden', 'true');
          sb.textContent = 'S';
          cell.appendChild(sb);
        } else if (crownSet.has(key) && !placed && !draft) {
          const cb = document.createElement('span');
          cb.className = 'cell-mode-badge';
          cb.setAttribute('aria-hidden', 'true');
          cb.textContent = '♛';
          cell.appendChild(cb);
        } else if (territoryMap.has(key)) {
          const tb = document.createElement('span');
          tb.className = 'cell-mode-badge territory-tag';
          tb.setAttribute('aria-hidden', 'true');
          tb.textContent = `P${territoryMap.get(key) + 1}`;
          cell.appendChild(tb);
        }

        if (bombMap.has(key)) {
          cell.classList.add('bomb-cell');
          ariaParts.push(`bomb fuse ${bombMap.get(key)}`);
          const badge = document.createElement('span');
          badge.className = 'cell-badge';
          badge.textContent = `💣${bombMap.get(key)}`;
          cell.appendChild(badge);
        }

        cell.setAttribute('aria-label', ariaParts.join(', '));

        cell.addEventListener('click', () => handleCellClick(x, y, bonus, placed, draft));
        cell.addEventListener('dragover', (ev) => {
          const canOverwrite = Boolean(matchState.itemMode?.overwriteArmed);
          if ((!placed || canOverwrite) && bonus?.type !== 'BLOCKED') ev.preventDefault();
        });
        cell.addEventListener('drop', (ev) => {
          ev.preventDefault();
          handleCellDrop(ev, x, y, bonus, placed, draft);
        });

        grid.appendChild(cell);
      }
    }

    if (view) {
      view.scrollLeft = scrolled.left;
      view.scrollTop = scrolled.top;
    }
    layoutBoardView();
    followLastPlay();
    if (boardHadFocus && cellToFocus && typeof cellToFocus.focus === 'function') {
      cellToFocus.focus({ preventScroll: true });
    }
    if (cursor && cursorKey !== boardCursorKey && boardZoom > 1.001) {
      revealSquares(cursor.x, cursor.y, cursor.x, cursor.y);
    }
    boardCursorKey = cursorKey;
  }

  function gridlockWordKey(w) {
    return `${w.axis || 'H'}_${w.startX ?? ''}_${w.startY ?? ''}_${w.word}`;
  }

  function gridlockWordCoords(w) {
    if (Array.isArray(w?.coords) && w.coords.length) {
      return w.coords.map((c) => `${c.x},${c.y}`);
    }
    if (typeof w?.startX === 'number' && typeof w?.startY === 'number' && typeof w?.length === 'number') {
      const out = [];
      for (let i = 0; i < w.length; i++) {
        const cx = w.axis === 'HORIZONTAL' ? w.startX + i : w.startX;
        const cy = w.axis === 'VERTICAL' ? w.startY + i : w.startY;
        out.push(`${cx},${cy}`);
      }
      return out;
    }
    return [];
  }

  function buildGridlockWordButton(w) {
    const key = gridlockWordKey(w);
    const isVert = w.axis === 'VERTICAL';
    const isActive = gridlockHighlightedWordKey === key;
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = `gl-word-btn${isVert ? ' axis-vert' : ''}${isActive ? ' active' : ''}`;
    btn.dataset.wordKey = key;
    btn.setAttribute('aria-pressed', isActive ? 'true' : 'false');
    btn.textContent = `${isVert ? '↓' : '→'} ${w.word} (+${w.score})`;
    btn.addEventListener('click', () => {
      if (gridlockHighlightedWordKey === key) {
        gridlockHighlightedWordKey = null;
      } else {
        gridlockHighlightedWordKey = key;
        if (typeof w.startX === 'number' && typeof w.startY === 'number') {
          gridlockSelectedCoord = { x: w.startX, y: w.startY };
        }
      }
      renderGridlockStage();
      renderSideFeeds();
    });
    return btn;
  }

  function shiftGridlockAndFollowSelection(axis, index, delta) {
    const gl = matchState?.gridlock;
    if (!gl || matchState.status === 'FINISHED') return;
    const n = gl.size;
    if (gridlockSelectedCoord) {
      if (axis === 'ROW' && gridlockSelectedCoord.y === index) {
        gridlockSelectedCoord = { x: ((gridlockSelectedCoord.x + delta) % n + n) % n, y: index };
      } else if (axis === 'COLUMN' && gridlockSelectedCoord.x === index) {
        gridlockSelectedCoord = { x: index, y: ((gridlockSelectedCoord.y + delta) % n + n) % n };
      }
    }
    dispatchAction({ type: 'GRIDLOCK_SHIFT', axis, index, delta });
  }

  function isDescendantOf(node, ancestor) {
    let cur = node;
    while (cur) {
      if (cur === ancestor) return true;
      cur = cur.parentNode || null;
    }
    return false;
  }

  function renderGridlockStage() {
    const stage = el('gridlock-stage');
    const gl = matchState.gridlock;
    if (!gl) return;
    const size = gl.size;
    const locked = matchState.status === 'FINISHED';
    const showPerimeterArrows = size <= 6;

    // Capture focus inside gridlock-stage before rebuilding so keyboard users never lose focus
    const activeEl = document.activeElement;
    const stageHadFocus = Boolean(activeEl && isDescendantOf(activeEl, stage));
    const restoreFocusKind = !stageHadFocus
      ? null
      : activeEl.classList?.contains('gl-cell')
        ? 'cell'
        : activeEl.classList?.contains('gl-word-btn')
          ? 'word'
          : activeEl.classList?.contains('gl-nudge-btn')
            ? 'nudge'
            : 'control';
    const restoreWordKey = restoreFocusKind === 'word' ? (activeEl.dataset?.wordKey || null) : null;
    const restoreNudgeKey = restoreFocusKind === 'nudge' ? (activeEl.dataset?.nudgeKey || null) : null;
    const restoreAriaLabel = stageHadFocus ? englishAttribute(activeEl, 'aria-label') : null;

    stage.style.gridTemplateColumns = '';
    stage.textContent = '';

    const words = gl.words || [];
    const highlightedWord = words.find((w) => gridlockWordKey(w) === gridlockHighlightedWordKey) || null;
    if (!highlightedWord) gridlockHighlightedWordKey = null;
    const spotlightSet = new Set(highlightedWord ? gridlockWordCoords(highlightedWord) : []);

    if (gridlockSelectedCoord) {
      gridlockSelectedCoord = {
        x: Math.max(0, Math.min(size - 1, gridlockSelectedCoord.x)),
        y: Math.max(0, Math.min(size - 1, gridlockSelectedCoord.y))
      };
    } else if (!showPerimeterArrows) {
      gridlockSelectedCoord = { x: Math.floor(size / 2), y: Math.floor(size / 2) };
    }

    const tilesMap = new Map(matchState.board.tiles.map((t) => [`${t.x},${t.y}`, t]));
    const hSet = new Set(gl.horizontalCells.map((c) => `${c.x},${c.y}`));
    const vSet = new Set(gl.verticalCells.map((c) => `${c.x},${c.y}`));
    const iSet = new Set(gl.intersectionCells.map((c) => `${c.x},${c.y}`));

    // 0. Android-matched Gridlock size switcher (5x5 Small, 10x10 Medium, 15x15 Large)
    const gridlockSizes = catalog?.gridlockSizes?.length
      ? catalog.gridlockSizes
      : [
          { id: 'GRIDLOCK_SMALL', label: 'Small (5×5)' },
          { id: 'GRIDLOCK_MEDIUM', label: 'Medium (10×10)' },
          { id: 'GRIDLOCK_LARGE', label: 'Large (15×15)' }
        ];
    const activeGlId = matchState.modeKind || (size <= 5 ? 'GRIDLOCK_SMALL' : (size >= 15 ? 'GRIDLOCK_LARGE' : 'GRIDLOCK_MEDIUM'));
    const sizeBar = document.createElement('div');
    sizeBar.id = 'gridlock-size-selector';
    sizeBar.className = 'gl-size-bar';
    sizeBar.setAttribute('role', 'group');
    sizeBar.setAttribute('aria-label', 'Daily Gridlock board size');
    const sizeBarLbl = document.createElement('span');
    sizeBarLbl.className = 'gl-size-bar-label';
    sizeBarLbl.textContent = 'Board Size';
    sizeBar.appendChild(sizeBarLbl);
    const sizeChips = document.createElement('div');
    sizeChips.className = 'gl-size-chips';
    for (const gs of gridlockSizes) {
      const isAct = gs.id === activeGlId;
      const chip = document.createElement('button');
      chip.type = 'button';
      chip.className = `gl-size-chip${isAct ? ' active' : ''}`;
      chip.dataset.gridlockSize = gs.id;
      chip.setAttribute('aria-pressed', isAct ? 'true' : 'false');
      chip.textContent = gs.label;
      chip.addEventListener('click', () => {
        if (gs.id === activeGlId) return;
        gridlockSelectedCoord = null;
        gridlockHighlightedWordKey = null;
        if (el('cfg-gridlock-size')) el('cfg-gridlock-size').value = gs.id;
        startModeSession({
          ...lastMatchConfig,
          gameMode: gs.id,
          mode: 'SOLO_AI',
          playerCount: 1
        });
      });
      sizeChips.appendChild(chip);
    }
    sizeBar.appendChild(sizeChips);
    stage.appendChild(sizeBar);

    // 1. Visual legend (color + directional bar shape so meaning never relies on color alone)
    const legend = document.createElement('div');
    legend.className = 'gl-legend';
    const legendItems = document.createElement('div');
    legendItems.className = 'gl-legend-items';
    for (const [cls, text] of [['horiz', 'Across (→)'], ['vert', 'Down (↓)'], ['both', 'Crossing (✚)']]) {
      const item = document.createElement('span');
      item.className = 'gl-legend-item';
      const sw = document.createElement('span');
      sw.className = `gl-swatch ${cls}`;
      sw.setAttribute('aria-hidden', 'true');
      const lbl = document.createElement('span');
      lbl.textContent = text;
      item.appendChild(sw);
      item.appendChild(lbl);
      legendItems.appendChild(item);
    }
    const hint = document.createElement('span');
    hint.className = 'gl-legend-hint';
    hint.textContent = showPerimeterArrows
      ? 'Drag row/col or tap arrows'
      : 'Drag row/col, or tap tile + nudge below';
    legend.appendChild(legendItems);
    legend.appendChild(hint);
    stage.appendChild(legend);

    // 2. Gridlock Matrix
    const matrix = document.createElement('div');
    matrix.className = showPerimeterArrows ? 'gl-matrix' : 'gl-matrix gl-compact-grid';
    matrix.setAttribute('role', 'grid');
    matrix.setAttribute('aria-label', `Daily Gridlock ${size} by ${size} puzzle`);
    matrix.style.gridTemplateColumns = showPerimeterArrows
      ? `auto repeat(${size}, minmax(0, 1fr)) auto`
      : `repeat(${size}, minmax(0, 1fr))`;

    const cellNodes = [];
    const setLaneHover = (axis, index, active) => {
      for (const cNode of cellNodes) {
        const cx = Number(cNode.dataset.x);
        const cy = Number(cNode.dataset.y);
        const hit = active && (axis === 'ROW' ? cy === index : cx === index);
        cNode.classList.toggle('gl-lane-hover', hit);
      }
    };

    const makeArrow = (label, aria, axis, index, delta) => {
      const b = document.createElement('button');
      b.type = 'button';
      b.className = 'gl-arrow-btn';
      b.textContent = label;
      b.setAttribute('aria-label', aria);
      b.disabled = locked;
      b.addEventListener('mouseenter', () => setLaneHover(axis, index, true));
      b.addEventListener('mouseleave', () => setLaneHover(axis, index, false));
      b.addEventListener('focus', () => setLaneHover(axis, index, true));
      b.addEventListener('blur', () => setLaneHover(axis, index, false));
      b.addEventListener('click', () => shiftGridlockAndFollowSelection(axis, index, delta));
      return b;
    };

    // Direct pointer swipe/drag state for intuitive shifting on touch and desktop
    let dragState = null;
    const clearDrag = () => { dragState = null; };
    const handlePointerMove = (ev) => {
      if (!dragState || ev.pointerId !== dragState.pointerId || dragState.shifted || locked) return;
      const dx = ev.clientX - dragState.startX;
      const dy = ev.clientY - dragState.startY;
      const thresh = Math.max(18, dragState.cellWidth * 0.38);
      if (Math.abs(dx) < thresh && Math.abs(dy) < thresh) return;
      dragState.shifted = true;
      if (Math.abs(dx) >= Math.abs(dy)) {
        shiftGridlockAndFollowSelection('ROW', dragState.y, dx > 0 ? 1 : -1);
      } else {
        shiftGridlockAndFollowSelection('COLUMN', dragState.x, dy > 0 ? 1 : -1);
      }
    };

    const makeTileCell = (x, y) => {
      const key = `${x},${y}`;
      const cell = document.createElement('div');
      cell.className = 'gl-cell';
      cell.setAttribute('role', 'gridcell');
      cell.dataset.x = String(x);
      cell.dataset.y = String(y);
      const isSelected = Boolean(gridlockSelectedCoord && gridlockSelectedCoord.x === x && gridlockSelectedCoord.y === y);
      const isRoving = isSelected || (!gridlockSelectedCoord && x === 0 && y === 0);
      cell.setAttribute('tabindex', isRoving ? '0' : '-1');
      if (isSelected) cell.classList.add('gl-selected');
      if (gridlockSelectedCoord && (gridlockSelectedCoord.x === x || gridlockSelectedCoord.y === y)) {
        cell.classList.add('gl-lane-active');
      }

      const t = tilesMap.get(key);
      const statusText = iSet.has(key)
        ? 'in horizontal and vertical words'
        : hSet.has(key)
          ? 'in horizontal word'
          : vSet.has(key)
            ? 'in vertical word'
            : 'not in a word';
      cell.setAttribute(
        'aria-label',
        `Row ${y + 1}, Column ${x + 1}: ${t ? `${t.symbol}, ${t.points} points` : 'empty'}, ${statusText}`
      );

      if (t) {
        const tileNode = createBoardTileNode(t.symbol, t.points, false, false, false);
        tileNode.classList.add('gl-tile');
        if (iSet.has(key)) tileNode.classList.add('gl-both');
        else if (hSet.has(key)) tileNode.classList.add('gl-horiz');
        else if (vSet.has(key)) tileNode.classList.add('gl-vert');
        if (spotlightSet.has(key)) tileNode.classList.add('gl-word-spotlight');
        cell.appendChild(tileNode);
      }

      cell.addEventListener('pointerdown', (ev) => {
        if (locked) return;
        const rect = cell.getBoundingClientRect();
        dragState = {
          pointerId: ev.pointerId,
          startX: ev.clientX,
          startY: ev.clientY,
          x,
          y,
          cellWidth: rect.width || 44,
          shifted: false
        };
        if (typeof cell.setPointerCapture === 'function') {
          try { cell.setPointerCapture(ev.pointerId); } catch {}
        }
      });
      cell.addEventListener('pointermove', handlePointerMove);
      cell.addEventListener('pointerup', (ev) => {
        const wasShift = Boolean(dragState && dragState.pointerId === ev.pointerId && dragState.shifted);
        clearDrag();
        if (wasShift) return;
        gridlockSelectedCoord = { x, y };
        const matchingWord = words.find((w) => gridlockWordCoords(w).includes(key));
        gridlockHighlightedWordKey = matchingWord ? gridlockWordKey(matchingWord) : null;
        renderGridlockStage();
        renderSideFeeds();
      });
      cell.addEventListener('pointercancel', clearDrag);

      cellNodes.push(cell);
      return cell;
    };

    if (showPerimeterArrows) {
      matrix.appendChild(document.createElement('div'));
      for (let x = 0; x < size; x++) {
        matrix.appendChild(makeArrow('▲', `Shift column ${x + 1} up`, 'COLUMN', x, -1));
      }
      matrix.appendChild(document.createElement('div'));

      for (let y = 0; y < size; y++) {
        matrix.appendChild(makeArrow('◀', `Shift row ${y + 1} left`, 'ROW', y, -1));
        for (let x = 0; x < size; x++) {
          matrix.appendChild(makeTileCell(x, y));
        }
        matrix.appendChild(makeArrow('▶', `Shift row ${y + 1} right`, 'ROW', y, 1));
      }

      matrix.appendChild(document.createElement('div'));
      for (let x = 0; x < size; x++) {
        matrix.appendChild(makeArrow('▼', `Shift column ${x + 1} down`, 'COLUMN', x, 1));
      }
      matrix.appendChild(document.createElement('div'));
    } else {
      for (let y = 0; y < size; y++) {
        for (let x = 0; x < size; x++) {
          matrix.appendChild(makeTileCell(x, y));
        }
      }
    }
    stage.appendChild(matrix);

    // 3. Precision Row/Column Nudge Controls for 10x10 & 15x15 (44x44 WCAG touch targets)
    if (!showPerimeterArrows && gridlockSelectedCoord) {
      const sel = gridlockSelectedCoord;
      const nudgeBar = document.createElement('div');
      nudgeBar.className = 'gl-nudge-bar';

      const makeNudgeGroup = (labelText, prevGlyph, prevAria, nextGlyph, nextAria, axis, idx) => {
        const grp = document.createElement('div');
        grp.className = 'gl-nudge-group';
        const prevBtn = document.createElement('button');
        prevBtn.type = 'button';
        prevBtn.className = 'gl-nudge-btn';
        prevBtn.dataset.nudgeKey = `${axis}:-1`;
        prevBtn.textContent = prevGlyph;
        prevBtn.setAttribute('aria-label', prevAria);
        prevBtn.disabled = locked;
        prevBtn.addEventListener('click', () => shiftGridlockAndFollowSelection(axis, idx, -1));

        const lbl = document.createElement('span');
        lbl.className = 'gl-nudge-label';
        lbl.textContent = labelText;

        const nextBtn = document.createElement('button');
        nextBtn.type = 'button';
        nextBtn.className = 'gl-nudge-btn';
        nextBtn.dataset.nudgeKey = `${axis}:1`;
        nextBtn.textContent = nextGlyph;
        nextBtn.setAttribute('aria-label', nextAria);
        nextBtn.disabled = locked;
        nextBtn.addEventListener('click', () => shiftGridlockAndFollowSelection(axis, idx, 1));

        grp.appendChild(prevBtn);
        grp.appendChild(lbl);
        grp.appendChild(nextBtn);
        return grp;
      };

      nudgeBar.appendChild(
        makeNudgeGroup(`Row ${sel.y + 1}`, '◀', `Shift row ${sel.y + 1} left`, '▶', `Shift row ${sel.y + 1} right`, 'ROW', sel.y)
      );
      nudgeBar.appendChild(
        makeNudgeGroup(`Col ${sel.x + 1}`, '▲', `Shift column ${sel.x + 1} up`, '▼', `Shift column ${sel.x + 1} down`, 'COLUMN', sel.x)
      );
      stage.appendChild(nudgeBar);
    }

    // 4. Inline Words Formed strip (immediately visible below the board; click any word to spotlight on grid)
    const wordsStrip = document.createElement('div');
    wordsStrip.className = 'gl-words-strip';
    const stripHead = document.createElement('div');
    stripHead.className = 'gl-words-strip-head';
    const stripTitle = document.createElement('span');
    stripTitle.textContent = `Words Formed (${gl.wordCount})`;
    stripHead.appendChild(stripTitle);
    if (gl.intersectionBonus > 0) {
      const ib = document.createElement('span');
      ib.className = 'hud-chip gold';
      ib.textContent = `✚ Crossings +${gl.intersectionBonus}`;
      stripHead.appendChild(ib);
    } else if (words.length) {
      const tip = document.createElement('span');
      tip.className = 'gl-legend-hint';
      tip.textContent = 'Tap a word to spotlight it';
      stripHead.appendChild(tip);
    }
    wordsStrip.appendChild(stripHead);

    if (!words.length) {
      const empty = document.createElement('span');
      empty.className = 'muted';
      empty.textContent = 'Shift rows & columns to align 3+ letter words.';
      wordsStrip.appendChild(empty);
    } else {
      const chipsWrap = document.createElement('div');
      chipsWrap.className = 'practice-word-chips';
      for (const w of words) {
        chipsWrap.appendChild(buildGridlockWordButton(w));
      }
      wordsStrip.appendChild(chipsWrap);
    }
    stage.appendChild(wordsStrip);

    // Restore keyboard focus inside gridlock-stage after DOM rebuild (WCAG 2.4.3 / 2.1.1)
    if (stageHadFocus) {
      let targetToFocus = null;
      if (restoreFocusKind === 'word' && restoreWordKey) {
        targetToFocus = Array.from(stage.querySelectorAll('.gl-word-btn'))
          .find((b) => b.dataset?.wordKey === restoreWordKey) || null;
      } else if (restoreFocusKind === 'nudge' && restoreNudgeKey) {
        targetToFocus = Array.from(stage.querySelectorAll('.gl-nudge-btn'))
          .find((b) => b.dataset?.nudgeKey === restoreNudgeKey) || null;
      } else if (restoreFocusKind === 'control' && restoreAriaLabel) {
        targetToFocus = Array.from(stage.querySelectorAll('button'))
          .find((b) => englishAttribute(b, 'aria-label') === restoreAriaLabel) || null;
      }
      if (!targetToFocus) {
        const fx = gridlockSelectedCoord ? gridlockSelectedCoord.x : 0;
        const fy = gridlockSelectedCoord ? gridlockSelectedCoord.y : 0;
        targetToFocus = cellNodes.find((c) => Number(c.dataset.x) === fx && Number(c.dataset.y) === fy) || cellNodes[0] || null;
      }
      if (targetToFocus && typeof targetToFocus.focus === 'function') {
        targetToFocus.focus();
      }
    }
  }

  function renderPracticeStage() {
    const stage = el('practice-stage');
    const rp = matchState.rackPractice;
    if (!rp) return;
    stage.textContent = '';

    // Sub-mode tabs (from shared core GameCatalog)
    const tabs = document.createElement('div');
    tabs.className = 'practice-tabs';
    const subModes = catalog?.practiceSubModes || [];
    for (const sm of subModes) {
      const b = document.createElement('button');
      b.type = 'button';
      b.className = rp.subMode === sm.id ? 'mode-tab active' : 'mode-tab';
      b.textContent = sm.label;
      b.addEventListener('click', () => {
        practiceDraftText = '';
        hookSelectedLetters.clear();
        dispatchAction({ type: 'PRACTICE_NEXT', subMode: sm.id });
      });
      tabs.appendChild(b);
    }
    stage.appendChild(tabs);

    if (rp.feedback) {
      const fb = document.createElement('div');
      fb.className = 'banner banner-shifty';
      fb.textContent = rp.feedback;
      stage.appendChild(fb);
    }

    if (rp.subMode === 'RACK') {
      const controls = document.createElement('div');
      controls.className = 'hud-row';

      const pmSel = document.createElement('select');
      pmSel.className = 'btn btn-sm';
      pmSel.setAttribute('aria-label', 'Practice mode');
      for (const pm of catalog.practiceModes || [{ id: 'STANDARD', name: 'Standard' }]) {
        const opt = document.createElement('option');
        opt.value = pm.id;
        opt.textContent = pm.name;
        if (pm.id === rp.practiceMode) opt.selected = true;
        pmSel.appendChild(opt);
      }
      pmSel.addEventListener('change', () => dispatchAction({ type: 'PRACTICE_NEXT', subMode: 'RACK', practiceMode: pmSel.value }));

      const stats = document.createElement('span');
      stats.className = 'muted';
      stats.textContent = `Found ${rp.foundWords?.length || 0} / ${rp.totalPossibleWords || 0} · Best: ${rp.bestScore || 0} pts${rp.hasBingo ? ' · ★ Bingo possible' : ''}`;

      controls.appendChild(pmSel);
      controls.appendChild(stats);
      stage.appendChild(controls);

      // Rack tiles
      const rackBox = document.createElement('div');
      rackBox.className = 'rack-row';
      for (const tile of matchState.rack) {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'rack-tile';
        btn.setAttribute('aria-label', tile.isBlank ? 'Blank tile, 0 points' : `Tile ${tile.symbol}, ${tile.points} points`);
        const l = document.createElement('span');
        l.className = 'tile-letter';
        l.textContent = tile.isBlank ? '?' : tile.symbol;
        const p = document.createElement('span');
        p.className = 'tile-points';
        p.textContent = String(tile.points);
        btn.appendChild(l);
        btn.appendChild(p);
        btn.addEventListener('click', () => {
          if (!tile.isBlank) {
            practiceDraftText += tile.symbol;
            const inp = el('practice-guess-input');
            if (inp) inp.value = practiceDraftText;
          }
        });
        rackBox.appendChild(btn);
      }
      stage.appendChild(rackBox);

      // Guess form
      const form = document.createElement('form');
      form.className = 'lookup-row';
      const input = document.createElement('input');
      input.id = 'practice-guess-input';
      input.type = 'text';
      input.setAttribute('aria-label', 'Guess a word from your rack');
      input.value = practiceDraftText;
      input.placeholder = 'Type or tap letters to guess a word…';
      input.autocomplete = 'off';
      input.spellcheck = false;
      input.addEventListener('input', () => { practiceDraftText = input.value; });
      const submitBtn = document.createElement('button');
      submitBtn.type = 'submit';
      submitBtn.className = 'btn btn-primary';
      submitBtn.textContent = 'Check';
      form.appendChild(input);
      form.appendChild(submitBtn);
      form.addEventListener('submit', (ev) => {
        ev.preventDefault();
        const w = input.value.trim();
        if (!w) return;
        practiceDraftText = '';
        dispatchAction({ type: 'PRACTICE_GUESS', word: w });
      });
      stage.appendChild(form);

      // Buttons
      const actions = document.createElement('div');
      actions.className = 'action-bar';
      const revBtn = document.createElement('button');
      revBtn.type = 'button';
      revBtn.className = 'btn btn-ghost';
      revBtn.textContent = rp.revealed ? 'Revealed' : 'Reveal Top Words';
      revBtn.disabled = Boolean(rp.revealed);
      revBtn.addEventListener('click', () => dispatchAction({ type: 'PRACTICE_REVEAL' }));

      const nextBtn = document.createElement('button');
      nextBtn.type = 'button';
      nextBtn.className = 'btn btn-primary';
      nextBtn.textContent = 'New Rack';
      nextBtn.addEventListener('click', () => {
        practiceDraftText = '';
        dispatchAction({ type: 'PRACTICE_NEXT', subMode: 'RACK' });
      });
      actions.appendChild(revBtn);
      actions.appendChild(nextBtn);
      stage.appendChild(actions);

      if (rp.foundWords?.length) {
        const chips = document.createElement('div');
        chips.className = 'practice-word-chips';
        for (const fw of rp.foundWords) {
          const ch = document.createElement('span');
          ch.className = fw.isBingo ? 'word-chip bingo' : 'word-chip found';
          ch.textContent = `${fw.word} (+${fw.score})`;
          chips.appendChild(ch);
        }
        stage.appendChild(chips);
      }

      if (rp.revealed && rp.allValidWords?.length) {
        const hdr = document.createElement('div');
        hdr.className = 'muted-label';
        hdr.textContent = 'Top Valid Words:';
        stage.appendChild(hdr);
        const chips = document.createElement('div');
        chips.className = 'practice-word-chips';
        for (const w of rp.allValidWords) {
          const ch = document.createElement('span');
          ch.className = w.found ? 'word-chip found' : (w.isBingo ? 'word-chip bingo' : 'word-chip');
          ch.textContent = `${w.word} (${w.score})`;
          chips.appendChild(ch);
        }
        stage.appendChild(chips);
      }
    } else if (rp.subMode === 'HOOK' && rp.hookDrill) {
      const hd = rp.hookDrill;
      const prompt = document.createElement('h3');
      prompt.style.margin = '0';
      const slot = hd.direction === 'FRONT' ? `[ ? ] + ${hd.baseWord}` : `${hd.baseWord} + [ ? ]`;
      prompt.textContent = `Hook Master: Which letters make a valid word with ${slot}?`;
      stage.appendChild(prompt);

      const grid = document.createElement('div');
      grid.className = 'hook-grid';
      const validSet = new Set(hd.validHooks || []);
      const guessedSet = new Set(hd.checked ? (hd.guessed || []) : Array.from(hookSelectedLetters));

      for (const letter of hd.candidates || []) {
        const b = document.createElement('button');
        b.type = 'button';
        b.className = 'hook-letter-btn';
        if (hd.checked) {
          if (validSet.has(letter)) {
            b.classList.add('correct');
            b.textContent = `${letter} ✓`;
            b.setAttribute('aria-label', `${letter}, valid hook`);
          } else if (guessedSet.has(letter)) {
            b.classList.add('wrong');
            b.textContent = `${letter} ✕`;
            b.setAttribute('aria-label', `${letter}, not a valid hook`);
          } else {
            b.textContent = letter;
            b.setAttribute('aria-label', letter);
          }
          b.disabled = true;
        } else {
          const isPicked = hookSelectedLetters.has(letter);
          b.textContent = letter;
          b.setAttribute('aria-pressed', isPicked ? 'true' : 'false');
          if (isPicked) b.classList.add('picked');
          b.addEventListener('click', () => {
            if (hookSelectedLetters.has(letter)) hookSelectedLetters.delete(letter);
            else hookSelectedLetters.add(letter);
            renderPracticeStage();
          });
        }
        grid.appendChild(b);
      }
      stage.appendChild(grid);

      const actions = document.createElement('div');
      actions.className = 'action-bar';
      if (!hd.checked) {
        const checkBtn = document.createElement('button');
        checkBtn.type = 'button';
        checkBtn.className = 'btn btn-primary';
        checkBtn.textContent = 'Check Hooks';
        checkBtn.addEventListener('click', () => dispatchAction({ type: 'PRACTICE_HOOK', letters: Array.from(hookSelectedLetters) }));
        actions.appendChild(checkBtn);
      }
      const nextBtn = document.createElement('button');
      nextBtn.type = 'button';
      nextBtn.className = 'btn';
      nextBtn.textContent = 'Next Hook Drill';
      nextBtn.addEventListener('click', () => {
        hookSelectedLetters.clear();
        dispatchAction({ type: 'PRACTICE_NEXT', subMode: 'HOOK' });
      });
      actions.appendChild(nextBtn);
      stage.appendChild(actions);
    } else if (rp.subMode === 'LEAVE' && rp.leaveQuiz) {
      const lq = rp.leaveQuiz;
      const prompt = document.createElement('h3');
      prompt.style.margin = '0';
      prompt.textContent = 'Rack-Leave Coach: Which play gives the strongest combined score + rack leave?';
      stage.appendChild(prompt);

      const rackBox = document.createElement('div');
      rackBox.className = 'rack-row';
      for (const tile of lq.rack || []) {
        const t = document.createElement('div');
        t.className = 'rack-tile';
        const l = document.createElement('span');
        l.className = 'tile-letter';
        l.textContent = tile.isBlank ? '?' : tile.symbol;
        const p = document.createElement('span');
        p.className = 'tile-points';
        p.textContent = String(tile.points);
        t.appendChild(l);
        t.appendChild(p);
        rackBox.appendChild(t);
      }
      stage.appendChild(rackBox);

      const opts = document.createElement('div');
      opts.className = 'target-list';
      for (const opt of lq.options || []) {
        const b = document.createElement('button');
        b.type = 'button';
        b.className = 'leave-option-btn';
        let prefix = '';
        if (lq.chosenIndex != null) {
          b.disabled = true;
          if (opt.index === lq.bestIndex) {
            b.classList.add('best');
            prefix = '✓ Best: ';
          } else if (opt.index === lq.chosenIndex) {
            b.classList.add('chosen-wrong');
            prefix = '✕ Your pick: ';
          }
        }
        const left = document.createElement('div');
        const strong = document.createElement('strong');
        strong.textContent = `${prefix}${opt.word} (+${opt.score} pts)`;
        const sub = document.createElement('div');
        sub.className = 'muted';
        sub.textContent = `Leave: ${(opt.leave || []).join(' ') || '(empty)'}`;
        left.appendChild(strong);
        left.appendChild(sub);

        const right = document.createElement('div');
        right.className = 'muted';
        if (lq.chosenIndex != null) {
          right.textContent = `Eq: ${opt.leaveEquity} · Total: ${opt.totalEquity}`;
        }
        b.appendChild(left);
        b.appendChild(right);
        b.addEventListener('click', () => dispatchAction({ type: 'PRACTICE_LEAVE', optionIndex: opt.index }));
        opts.appendChild(b);
      }
      stage.appendChild(opts);

      const nextBtn = document.createElement('button');
      nextBtn.type = 'button';
      nextBtn.className = 'btn btn-primary';
      nextBtn.textContent = 'Next Leave Quiz';
      nextBtn.addEventListener('click', () => dispatchAction({ type: 'PRACTICE_NEXT', subMode: 'LEAVE' }));
      stage.appendChild(nextBtn);
    } else if (rp.subMode === 'DECK') {
      const deckSel = document.createElement('select');
      deckSel.className = 'btn';
      deckSel.setAttribute('aria-label', 'Curated word deck');
      for (const dk of catalog.curatedDecks || [{ id: 'TWO_LETTER', name: '2-Letter Words' }]) {
        const opt = document.createElement('option');
        opt.value = dk.id;
        opt.textContent = dk.name;
        if (dk.id === rp.deckKind) opt.selected = true;
        deckSel.appendChild(opt);
      }
      deckSel.addEventListener('change', () => dispatchAction({ type: 'PRACTICE_NEXT', subMode: 'DECK', deckKind: deckSel.value }));
      stage.appendChild(deckSel);

      const chips = document.createElement('div');
      chips.className = 'practice-word-chips';
      for (const w of rp.deckWords || []) {
        const ch = document.createElement('span');
        ch.className = 'word-chip';
        ch.textContent = w;
        chips.appendChild(ch);
      }
      stage.appendChild(chips);
    }
  }

  function createBoardTileNode(symbol, points, isBlank, isDraft, isLastTurn) {
    const node = document.createElement('div');
    node.className = 'board-tile';
    if (isDraft) node.classList.add('is-draft');
    if (isLastTurn) node.classList.add('is-last-turn');
    if (isBlank) node.classList.add('is-blank');

    const letter = document.createElement('span');
    letter.className = symbol.length > 1 ? 'tile-letter digraph' : 'tile-letter';
    letter.textContent = symbol;

    const pts = document.createElement('span');
    pts.className = 'tile-points';
    pts.textContent = isBlank ? '' : String(points);

    node.appendChild(letter);
    node.appendChild(pts);
    return node;
  }

  function renderRack() {
    const row = el('rack-row');
    row.textContent = '';
    row.classList.toggle('is-long', (matchState.rack?.length || 0) > 10);
    const draftIds = new Set(draftPlacements.map((d) => d.tileId));
    const humanCanAct = canHumanAct();

    // While the computer plays, whoever holds the device must not see another person's tiles.
    const hideRack = matchState.activeIsAi && !matchState.simultaneousPlay && isDeviceShared();
    for (const tile of hideRack ? [] : matchState.rack || []) {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'rack-tile';
      btn.setAttribute('role', 'listitem');
      const isPlaced = draftIds.has(tile.id);
      const isSelected = !swapMode && !giftMode && selectedRackTileId === tile.id;
      const isSwapPicked = swapMode && swapSelectedIds.has(tile.id);
      if (isPlaced) btn.classList.add('placed-draft');
      if (isSelected) btn.classList.add('selected');
      if (isSwapPicked) btn.classList.add('swap-picked');
      const tileLabel = tile.isBlank ? 'Blank tile, 0 points' : `Tile ${tile.symbol}, ${tile.points} points`;
      const stateSuffix = isPlaced ? ', placed on board' : isSwapPicked ? ', marked for swap' : isSelected ? ', selected' : '';
      btn.setAttribute('aria-label', `${tileLabel}${stateSuffix}`);
      btn.setAttribute('aria-pressed', (isSelected || isSwapPicked) ? 'true' : 'false');

      const letter = document.createElement('span');
      const sym = tile.isBlank ? '?' : tile.symbol;
      letter.className = sym.length > 1 ? 'tile-letter digraph' : 'tile-letter';
      letter.textContent = sym;

      const pts = document.createElement('span');
      pts.className = 'tile-points';
      pts.textContent = tile.isBlank ? '0' : String(tile.points);

      btn.appendChild(letter);
      btn.appendChild(pts);

      btn.draggable = humanCanAct && !isPlaced && !swapMode && !giftMode;
      btn.addEventListener('dragstart', (ev) => {
        ev.dataTransfer.setData('text/plain', JSON.stringify({ from: 'rack', tileId: tile.id }));
      });
      btn.addEventListener('click', () => handleRackTileClick(tile, isPlaced));

      row.appendChild(btn);
    }

    const banner = el('swap-banner');
    if (giftMode) {
      el('swap-banner-text').textContent = 'Co-op Gift: click any tile on your rack to send it to your partner.';
      el('btn-swap-confirm').classList.add('hidden');
      banner.classList.remove('hidden');
    } else if (swapMode) {
      el('swap-banner-text').textContent = 'Swap mode: select tiles to exchange, then confirm.';
      el('btn-swap-confirm').classList.remove('hidden');
      el('btn-swap-confirm').disabled = swapSelectedIds.size === 0;
      banner.classList.remove('hidden');
    } else {
      banner.classList.add('hidden');
    }
  }

  function renderSideFeeds() {
    if (matchState.modeFamily === 'ITEM_MODE' && matchState.itemMode?.events?.length) {
      el('commentary-heading').textContent = 'Item Arena Feed';
      const body = el('commentary-body');
      body.textContent = '';
      for (const ev of matchState.itemMode.events.slice(0, 5)) {
        const p = document.createElement('p');
        p.style.margin = '0 0 6px';
        p.textContent = `${ev.isItem ? '✦ ' : ''}${ev.actor}: ${ev.message}`;
        body.appendChild(p);
      }
      return;
    }
    if (matchState.modeFamily === 'FREE_FOR_ALL' && matchState.ffa?.events?.length) {
      el('commentary-heading').textContent = 'Live Arena Feed';
      const body = el('commentary-body');
      body.textContent = '';
      for (const ev of matchState.ffa.events.slice(0, 5)) {
        const p = document.createElement('p');
        p.style.margin = '0 0 6px';
        p.textContent = ev.expandedTo > 0
          ? `Board expanded to ${ev.expandedTo}×${ev.expandedTo}!`
          : `${ev.actor}: ${ev.word || ev.kind} ${ev.scoreDelta > 0 ? `(+${ev.scoreDelta})` : ''}`;
        body.appendChild(p);
      }
      return;
    }
    if (matchState.modeFamily === 'GRIDLOCK' && matchState.gridlock) {
      // Words Formed are rendered once inline inside #gridlock-stage (.gl-words-strip);
      // #commentary-panel and #history-panel stay hidden in Gridlock.
      el('commentary-body').textContent = '';
      return;
    }
    el('commentary-heading').textContent = 'Table Talk';
  }

  function populateHistoryListElement(list) {
    if (!list) return;
    list.textContent = '';
    if (matchState.modeFamily === 'DUPLICATE' && matchState.duplicate?.rounds?.length) {
      for (const r of matchState.duplicate.rounds) {
        const li = document.createElement('li');
        li.className = 'history-item';
        const left = document.createElement('div');
        left.textContent = `R${r.roundNumber}: You (${r.humanWords.join(', ') || 'Pass'}) vs AI (${r.aiWords.join(', ') || 'Pass'})`;
        const right = document.createElement('span');
        right.className = 'history-pts';
        right.textContent = `${r.humanScore} / ${r.aiScore}`;
        li.appendChild(left);
        li.appendChild(right);
        list.appendChild(li);
      }
      return;
    }

    if (!matchState.history?.length) {
      const li = document.createElement('li');
      li.className = 'muted';
      li.textContent = matchState.modeFamily === 'DAILY_BOARD_CLEAR'
        ? 'No words peeled yet.'
        : 'No turns played yet.';
      list.appendChild(li);
      return;
    }
    for (const item of matchState.history) {
      const li = document.createElement('li');
      li.className = 'history-item';
      const left = document.createElement('div');
      const who = document.createElement('span');
      who.className = 'muted';
      who.textContent = `#${item.turnNumber} ${item.playerName}: `;
      who.setAttribute('translate', 'no');
      const what = document.createElement('span');
      what.className = 'history-words';
      if (item.action === 'PLAY' || item.action === 'PEEL') {
        what.textContent = item.words.map((w) => w.word).join(', ');
      } else if (item.action === 'SWAP') {
        what.textContent = 'Swapped tiles';
      } else if (item.action === 'PASS') {
        what.textContent = 'Passed';
      } else {
        what.textContent = 'Resigned';
      }
      left.appendChild(who);
      left.appendChild(what);
      const right = document.createElement('span');
      right.className = 'history-pts';
      right.textContent = item.scoreDelta > 0 ? `+${item.scoreDelta}` : '0';
      li.appendChild(left);
      li.appendChild(right);
      list.appendChild(li);
    }
  }

  function renderHistory() {
    el('history-heading').textContent = (matchState.modeFamily === 'DUPLICATE' && matchState.duplicate?.rounds?.length)
      ? 'Duplicate Rounds'
      : matchState.modeFamily === 'DAILY_BOARD_CLEAR'
        ? 'Peeled Words'
        : 'Turn Log';
    populateHistoryListElement(el('history-list'));
    populateHistoryListElement(el('modal-history-list'));
  }

  // A guest's moves go to the host, so they have to wait while either of them is reconnecting.
  function isWaitingForRoom() {
    return isLiveMultiplayerGuest() && Boolean(mp.isWaitingForConnection?.());
  }

  function canHumanAct() {
    if (!matchState || matchState.status !== 'IN_PROGRESS' || aiBusy || hasLostHostedMatch() || isWaitingForRoom()) return false;
    if (matchState.special?.awaitingDraftPick) return false;
    if (matchState.simultaneousPlay) return true;
    if (mp && mp.isActive() && mp.status === 'IN_MATCH') {
      return matchState.activeSeatIndex === mp.mySeatIndex;
    }
    return !matchState.activeIsAi;
  }

  function handleRackTileClick(tile, isPlaced) {
    if (!canHumanAct()) return;
    if (giftMode) {
      giftMode = false;
      dispatchAction({ type: 'COOP_GIFT', tileId: tile.id });
      return;
    }
    if (swapMode) {
      if (swapSelectedIds.has(tile.id)) swapSelectedIds.delete(tile.id);
      else swapSelectedIds.add(tile.id);
      renderRack();
      return;
    }
    if (isPlaced) {
      draftPlacements = draftPlacements.filter((d) => d.tileId !== tile.id);
      selectedRackTileId = tile.id;
      renderAll();
      return;
    }
    selectedRackTileId = selectedRackTileId === tile.id ? null : tile.id;
    renderRack();
  }

  function handleCellClick(x, y, bonus, placed, draft) {
    // Daily Board Clear: click occupied board tiles to toggle Peel selection
    if (matchState.modeFamily === 'DAILY_BOARD_CLEAR') {
      if (!canHumanAct() || !placed) return;
      const idx = peelSelectedCoords.findIndex((c) => c.x === x && c.y === y);
      if (idx >= 0) peelSelectedCoords.splice(idx, 1);
      else peelSelectedCoords.push({ x, y });
      renderBoard();
      refreshPreview();
      updateActionButtons();
      return;
    }

    const canOverwrite = Boolean(matchState.itemMode?.overwriteArmed);

    if (draft) {
      draftPlacements = draftPlacements.filter((d) => !(d.x === x && d.y === y));
      selectedRackTileId = draft.tileId;
      renderAll();
      return;
    }

    if (placed && (!canOverwrite || selectedRackTileId === null)) {
      if (placed.takenBlank) {
        returnBlank(x, y);
        return;
      }
      const letter = letterForBlank(placed);
      if (letter) {
        takeBlank(placed, letter);
        return;
      }
      if (!isMultiplayerGuest()) openTileInspector(x, y);
      return;
    }
    if (!canHumanAct() || swapMode || giftMode) return;
    if (bonus?.type === 'BLOCKED') return;

    if (selectedRackTileId !== null) {
      placeTileAt(selectedRackTileId, x, y);
      selectedRackTileId = null;
      return;
    }

    if (cursor && cursor.x === x && cursor.y === y) {
      cursor = { x, y, dir: cursor.dir === 'H' ? 'V' : 'H' };
    } else {
      cursor = { x, y, dir: cursor ? cursor.dir : 'H' };
    }
    renderBoard();
  }

  function handleCellDrop(ev, x, y, bonus, placed, draft) {
    const canOverwrite = Boolean(matchState.itemMode?.overwriteArmed);
    if (!canHumanAct() || swapMode || giftMode || (placed && !canOverwrite) || bonus?.type === 'BLOCKED') return;
    let payload = null;
    try { payload = JSON.parse(ev.dataTransfer.getData('text/plain')); } catch { return; }
    if (!payload || typeof payload.tileId !== 'number') return;
    if (draft) draftPlacements = draftPlacements.filter((d) => !(d.x === x && d.y === y));
    if (payload.from === 'board') draftPlacements = draftPlacements.filter((d) => d.tileId !== payload.tileId);
    placeTileAt(payload.tileId, x, y);
  }

  // ---- Taking a blank off the board ("Steal Blank" rules) ----
  // Until the play is sent, matchState shows the exchange: the letter tile on the board, the blank on the rack.

  /** The rack tile that can take the place of the [placed] blank, if the rules and the rack allow it. */
  function letterForBlank(placed) {
    if (!matchState.allowStealBlank || !placed?.isBlank || !placed.symbol || !canHumanAct() || swapMode || giftMode) return null;
    if (matchState.itemMode?.cagedCoords?.some((c) => c.x === placed.x && c.y === placed.y)) return null;
    const draftIds = new Set(draftPlacements.map((d) => d.tileId));
    return matchState.rack.find((t) =>
      !t.isBlank && !draftIds.has(t.id) && t.symbol.toUpperCase() === placed.symbol.toUpperCase()) || null;
  }

  function withBlankTaken(state, ex) {
    const placed = state.board.tiles.find((t) => t.x === ex.x && t.y === ex.y && t.isBlank && t.tileId === ex.blankId);
    const letter = (state.rack || []).find((t) => t.id === ex.tileId && !t.isBlank);
    if (!placed || !letter) return null;
    const shown = { ...placed, tileId: letter.id, symbol: letter.symbol, points: letter.points, isBlank: false, takenBlank: { placed, letter } };
    return {
      ...state,
      rack: state.rack.map((t) => (t === letter ? { id: placed.tileId, symbol: '', points: 0, isBlank: true } : t)),
      board: { ...state.board, tiles: state.board.tiles.map((t) => (t === placed ? shown : t)) }
    };
  }

  function withBlankReturned(state, ex) {
    const shown = state?.board?.tiles?.find((t) => t.x === ex.x && t.y === ex.y && t.takenBlank);
    if (!shown) return state;
    const { placed, letter } = shown.takenBlank;
    return {
      ...state,
      rack: state.rack.map((t) => (t.id === placed.tileId ? letter : t)),
      board: { ...state.board, tiles: state.board.tiles.map((t) => (t === shown ? placed : t)) }
    };
  }

  /** Shows the blanks already taken on a newer [state], and forgets those it no longer allows. */
  function keepBlankExchanges(state) {
    let next = state;
    blankExchanges = blankExchanges.filter((ex) => {
      const taken = withBlankTaken(next, ex);
      if (taken) next = taken;
      return Boolean(taken);
    });
    return next;
  }

  function takeBlank(placed, letter) {
    const ex = { x: placed.x, y: placed.y, tileId: letter.id, blankId: placed.tileId };
    blankExchanges.push(ex);
    matchState = withBlankTaken(matchState, ex);
    selectedRackTileId = placed.tileId;
    setCommentary(null, 'You took the blank. Place it with your word, or tap its square again to put it back.');
    renderAll();
  }

  function returnBlank(x, y) {
    const ex = blankExchanges.find((e) => e.x === x && e.y === y);
    if (!ex) return;
    blankExchanges = blankExchanges.filter((e) => e !== ex);
    draftPlacements = draftPlacements.filter((d) => d.tileId !== ex.blankId);
    if (selectedRackTileId === ex.blankId) selectedRackTileId = null;
    matchState = withBlankReturned(matchState, ex);
    renderAll();
  }

  /** Takes back everything that was put down but not played. */
  function clearDraft() {
    draftPlacements = [];
    for (const ex of blankExchanges) matchState = withBlankReturned(matchState, ex);
    blankExchanges = [];
  }

  /** The play as the engine reads it. */
  function draftedPlay() {
    return {
      placements: draftPlacements,
      ...(blankExchanges.length ? { blankExchanges: blankExchanges.map(({ x, y, tileId }) => ({ x, y, tileId })) } : {})
    };
  }

  function placeTileAt(tileId, x, y, blankOverride = null) {
    const tile = matchState.rack.find((t) => t.id === tileId);
    if (!tile) return;
    if (tile.isBlank && !blankOverride) {
      pendingBlankPlacement = { tileId, x, y };
      openBlankPicker();
      return;
    }
    draftPlacements = draftPlacements.filter((d) => d.tileId !== tileId && !(d.x === x && d.y === y));
    draftPlacements.push({ x, y, tileId, blank: tile.isBlank ? blankOverride : '' });
    if (cursor && cursor.x === x && cursor.y === y) {
      cursor = advanceCursorFrom(x, y, cursor.dir);
    }
    renderAll();
  }

  function advanceCursorFrom(x, y, dir) {
    const b = matchState.board;
    const occupied = new Set([
      ...b.tiles.map((t) => `${t.x},${t.y}`),
      ...draftPlacements.map((d) => `${d.x},${d.y}`),
      ...b.bonuses.filter((bn) => bn.type === 'BLOCKED').map((bn) => `${bn.x},${bn.y}`)
    ]);
    let nx = x;
    let ny = y;
    const maxSteps = Math.max(b.width, b.height);
    for (let step = 0; step < maxSteps; step++) {
      if (dir === 'H') {
        nx = matchState.wrapH ? (nx + 1) % b.width : nx + 1;
        if (nx >= b.width) return null;
      } else {
        ny = matchState.wrapV ? (ny + 1) % b.height : ny + 1;
        if (ny >= b.height) return null;
      }
      if (!occupied.has(`${nx},${ny}`)) return { x: nx, y: ny, dir };
    }
    return null;
  }

  const ALL_MODAL_IDS = [
    'modal-new-game', 'modal-new-match', 'modal-ruleset-editor', 'modal-multiplayer',
    'modal-display', 'modal-dictionaries', 'modal-how-to-play', 'modal-item-target',
    'modal-blank', 'modal-lookup', 'modal-bag', 'modal-inspect', 'modal-handoff'
  ];
  const DISMISSIBLE_MODAL_IDS = ALL_MODAL_IDS.filter((id) => id !== 'modal-handoff');
  const openModalStack = [];
  const lastFocusBeforeModal = new Map();

  function getOpenModals() {
    return ALL_MODAL_IDS
      .map((id) => el(id))
      .filter((node) => node && !node.classList.contains('hidden'));
  }

  function getTopOpenModal() {
    for (let i = openModalStack.length - 1; i >= 0; i--) {
      const node = el(openModalStack[i]);
      if (node && !node.classList.contains('hidden')) return node;
    }
    const visible = getOpenModals();
    return visible.length ? visible[visible.length - 1] : null;
  }

  function anyModalOpen() {
    return getOpenModals().length > 0;
  }

  function getModalFocusableElements(modalNode) {
    if (!modalNode) return [];
    const selector = [
      'a[href]',
      'button:not([disabled])',
      'input:not([disabled]):not([type="hidden"])',
      'select:not([disabled])',
      'textarea:not([disabled])',
      'summary',
      '[tabindex]:not([tabindex="-1"])'
    ].join(', ');
    return Array.from(modalNode.querySelectorAll(selector)).filter((node) => {
      if (node.closest?.('.hidden')) return false;
      if (node.disabled || node.getAttribute?.('disabled') !== null || node.getAttribute?.('aria-hidden') === 'true') return false;
      return true;
    });
  }

  function syncBackgroundModalInert() {
    const openModals = getOpenModals();
    const topModal = getTopOpenModal();
    const hasOpen = openModals.length > 0;
    for (const bgId of ['screen-home', 'screen-match']) {
      const bg = el(bgId);
      if (!bg) continue;
      if (hasOpen) {
        bg.inert = true;
        bg.setAttribute('aria-hidden', 'true');
      } else {
        bg.inert = false;
        bg.removeAttribute('aria-hidden');
      }
    }
    for (const modal of openModals) {
      const isTop = modal === topModal;
      modal.inert = !isTop;
      if (isTop) modal.removeAttribute('aria-hidden');
      else modal.setAttribute('aria-hidden', 'true');
    }
  }

  function openModal(modalId, focusTarget = null) {
    const modal = el(modalId);
    if (!modal) return;
    const prevActive = document.activeElement;
    if (prevActive && typeof prevActive.focus === 'function' && !modal.contains?.(prevActive)) {
      lastFocusBeforeModal.set(modalId, prevActive);
    }
    modal.classList.remove('hidden');
    const existingIdx = openModalStack.indexOf(modalId);
    if (existingIdx >= 0) openModalStack.splice(existingIdx, 1);
    openModalStack.push(modalId);
    syncBackgroundModalInert();
    scheduleHistorySync();

    const target = focusTarget || getModalFocusableElements(modal)[0] || modal.querySelector?.('.modal-card') || modal;
    if (target) {
      if (target.getAttribute?.('tabindex') === null && !['BUTTON', 'INPUT', 'SELECT', 'TEXTAREA', 'A', 'SUMMARY'].includes(target.tagName)) {
        target.setAttribute?.('tabindex', '-1');
      }
      target.focus?.();
    }
  }

  function closeModal(modalId) {
    const modal = el(modalId);
    if (!modal) return;
    const wasOpen = !modal.classList.contains('hidden');
    modal.classList.add('hidden');
    modal.inert = false;
    modal.removeAttribute('aria-hidden');
    const idx = openModalStack.indexOf(modalId);
    if (idx >= 0) openModalStack.splice(idx, 1);
    if (modalId === 'modal-new-match') clearPendingCustomDict();
    syncBackgroundModalInert();
    scheduleHistorySync();

    if (!wasOpen) return;
    const nextTop = getTopOpenModal();
    if (nextTop) {
      const nextTarget = getModalFocusableElements(nextTop)[0] || nextTop.querySelector?.('.modal-card') || nextTop;
      nextTarget?.focus?.();
      lastFocusBeforeModal.delete(modalId);
      return;
    }
    const prev = lastFocusBeforeModal.get(modalId);
    lastFocusBeforeModal.delete(modalId);
    if (prev && prev.isConnected !== false && !prev.closest?.('.hidden') && typeof prev.focus === 'function') {
      prev.focus();
    }
  }

  function handleKeyDown(ev) {
    if (ev.key === 'Tab') {
      const topModal = getTopOpenModal();
      if (topModal) {
        const focusables = getModalFocusableElements(topModal);
        if (focusables.length === 0) {
          ev.preventDefault();
          return;
        }
        const first = focusables[0];
        const last = focusables[focusables.length - 1];
        const active = document.activeElement;
        if (ev.shiftKey) {
          if (active === first || !topModal.contains(active)) {
            ev.preventDefault();
            last.focus();
          }
        } else if (active === last || !topModal.contains(active)) {
          ev.preventDefault();
          first.focus();
        }
        return;
      }
    }
    if (ev.key === 'Escape') {
      const topModal = getTopOpenModal();
      if (topModal && DISMISSIBLE_MODAL_IDS.includes(topModal.id)) {
        closeModal(topModal.id);
        closeMatchOverflowMenu();
        ev.preventDefault();
        return;
      }
      if (el('match-overflow-menu') && !el('match-overflow-menu').classList.contains('hidden')) {
        closeMatchOverflowMenu();
        el('btn-match-menu')?.focus();
        ev.preventDefault();
        return;
      }
    }
    if (activeScreen !== 'match') return;
    if (!canHumanAct() || swapMode || giftMode || anyModalOpen()) return;
    if (ev.target && ['INPUT', 'SELECT', 'TEXTAREA'].includes(ev.target.tagName)) return;
    if (matchState.modeFamily === 'RACK_PRACTICE') return;
    if (matchState.modeFamily === 'GRIDLOCK') {
      const gl = matchState.gridlock;
      if (!gl || !gl.size) return;
      if (ev.key === 'Escape' && gridlockHighlightedWordKey) {
        gridlockHighlightedWordKey = null;
        renderGridlockStage();
        renderSideFeeds();
        ev.preventDefault();
        return;
      }
      if (['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(ev.key)) {
        ev.preventDefault();
        const n = gl.size;
        const cur = gridlockSelectedCoord || { x: Math.floor(n / 2), y: Math.floor(n / 2) };
        if (ev.shiftKey) {
          gridlockSelectedCoord = cur;
          if (ev.key === 'ArrowLeft') shiftGridlockAndFollowSelection('ROW', cur.y, -1);
          else if (ev.key === 'ArrowRight') shiftGridlockAndFollowSelection('ROW', cur.y, 1);
          else if (ev.key === 'ArrowUp') shiftGridlockAndFollowSelection('COLUMN', cur.x, -1);
          else if (ev.key === 'ArrowDown') shiftGridlockAndFollowSelection('COLUMN', cur.x, 1);
        } else {
          const nx = ev.key === 'ArrowLeft' ? (cur.x - 1 + n) % n : ev.key === 'ArrowRight' ? (cur.x + 1) % n : cur.x;
          const ny = ev.key === 'ArrowUp' ? (cur.y - 1 + n) % n : ev.key === 'ArrowDown' ? (cur.y + 1) % n : cur.y;
          gridlockSelectedCoord = { x: nx, y: ny };
          renderGridlockStage();
          const nextCell = el('gridlock-stage')?.querySelector(`.gl-cell[data-x="${nx}"][data-y="${ny}"]`);
          if (nextCell && typeof nextCell.focus === 'function') nextCell.focus();
        }
      }
      return;
    }

    if (ev.key === 'Escape') {
      if (draftPlacements.length || blankExchanges.length || peelSelectedCoords.length) {
        recallDraft();
        ev.preventDefault();
      }
      return;
    }
    if (['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(ev.key)) {
      if (matchState.modeFamily === 'DAILY_BOARD_CLEAR') return;
      const b = matchState.board;
      if (!b || !b.width || !b.height) return;
      ev.preventDefault();
      if (!cursor) {
        cursor = {
          x: Math.floor(b.width / 2),
          y: Math.floor(b.height / 2),
          dir: (ev.key === 'ArrowUp' || ev.key === 'ArrowDown') ? 'V' : 'H'
        };
      } else {
        let { x, y, dir } = cursor;
        if (ev.key === 'ArrowLeft') {
          x = matchState.wrapH ? (x - 1 + b.width) % b.width : Math.max(0, x - 1);
          dir = 'H';
        } else if (ev.key === 'ArrowRight') {
          x = matchState.wrapH ? (x + 1) % b.width : Math.min(b.width - 1, x + 1);
          dir = 'H';
        } else if (ev.key === 'ArrowUp') {
          y = matchState.wrapV ? (y - 1 + b.height) % b.height : Math.max(0, y - 1);
          dir = 'V';
        } else if (ev.key === 'ArrowDown') {
          y = matchState.wrapV ? (y + 1) % b.height : Math.min(b.height - 1, y + 1);
          dir = 'V';
        }
        cursor = { x, y, dir };
      }
      renderBoard();
      return;
    }
    const isBoardCell = Boolean(ev.target?.classList?.contains('cell'));
    const isInteractiveControl = Boolean(
      !isBoardCell &&
      ev.target &&
      (
        ['BUTTON', 'A', 'SUMMARY'].includes(ev.target.tagName) ||
        ev.target.closest?.('button, a, [role="button"], [role="menuitem"], [role="tab"]')
      )
    );
    if (ev.key === 'Enter') {
      if (isInteractiveControl) return;
      if (!el('btn-play').disabled) {
        commitPlay();
        ev.preventDefault();
      } else if (isBoardCell) {
        const cx = Number(ev.target.dataset?.x);
        const cy = Number(ev.target.dataset?.y);
        if (Number.isInteger(cx) && Number.isInteger(cy)) {
          if (cursor && cursor.x === cx && cursor.y === cy) {
            cursor = { x: cx, y: cy, dir: cursor.dir === 'H' ? 'V' : 'H' };
          } else {
            cursor = { x: cx, y: cy, dir: cursor ? cursor.dir : 'H' };
          }
          renderBoard();
          ev.preventDefault();
        }
      }
      return;
    }
    if (ev.key === ' ') {
      if (isInteractiveControl) return;
      ev.preventDefault();
      if (isBoardCell) {
        const cx = Number(ev.target.dataset?.x);
        const cy = Number(ev.target.dataset?.y);
        if (Number.isInteger(cx) && Number.isInteger(cy)) {
          if (cursor && cursor.x === cx && cursor.y === cy) {
            cursor = { x: cx, y: cy, dir: cursor.dir === 'H' ? 'V' : 'H' };
          } else {
            cursor = { x: cx, y: cy, dir: cursor ? cursor.dir : 'H' };
          }
          renderBoard();
          return;
        }
      }
      cycleSortRack();
      return;
    }
    if (ev.key === 'Backspace') {
      if (draftPlacements.length) {
        const last = draftPlacements.pop();
        cursor = { x: last.x, y: last.y, dir: cursor ? cursor.dir : 'H' };
        renderAll();
        ev.preventDefault();
      }
      return;
    }
    if (!cursor || matchState.modeFamily === 'DAILY_BOARD_CLEAR') return;

    const typed = ev.key.toUpperCase();
    if (typed.length !== 1 || ev.ctrlKey || ev.metaKey || ev.altKey) return;

    const draftIds = new Set(draftPlacements.map((d) => d.tileId));
    const available = matchState.rack.filter((t) => !draftIds.has(t.id));
    let matchTile = available.find((t) => !t.isBlank && t.symbol.toUpperCase() === typed);
    let blankAssign = null;
    if (!matchTile) {
      const blankTile = available.find((t) => t.isBlank);
      if (blankTile && matchState.blankChoices.includes(typed)) {
        matchTile = blankTile;
        blankAssign = typed;
      }
    }
    if (!matchTile) return;

    ev.preventDefault();
    const { x, y } = cursor;
    placeTileAt(matchTile.id, x, y, blankAssign);
  }

  function refreshPreview() {
    const bar = el('preview-bar');
    const textEl = el('preview-text');
    const scoreEl = el('preview-score');
    bar.classList.remove('is-valid', 'is-invalid');
    scoreEl.classList.add('hidden');
    lastPreviewValid = false;
    lastPreviewScore = 0;
    if (matchState) renderLesson(); // Placing the first tile moves it on

    if (!matchState || matchState.status !== 'IN_PROGRESS') {
      textEl.textContent = matchState?.endReason || 'Finished.';
      return;
    }
    if (hasLostHostedMatch()) {
      textEl.textContent = 'You are no longer connected to this match.';
      return;
    }
    if (isWaitingForRoom()) {
      textEl.textContent = mp.hostAway
        ? 'The host lost their connection. The game goes on when they are back.'
        : 'Connection lost. Taking you back to the game…';
      return;
    }
    if (matchState.modeFamily === 'DAILY_BOARD_CLEAR') {
      if (!peelSelectedCoords.length) {
        textEl.textContent = 'Click tiles on the board forming a valid horizontal or vertical word to peel them.';
        return;
      }
      const res = callJson(wasm.previewSeatMove, 0, JSON.stringify(peelSelectedCoords));
      if (res.valid) {
        lastPreviewValid = true;
        lastPreviewScore = res.totalScore;
        bar.classList.add('is-valid');
        textEl.textContent = `Peel: ${(res.words || []).map((w) => w.word).join(', ')}`;
        scoreEl.textContent = `+${res.totalScore} pts`;
        scoreEl.classList.remove('hidden');
      } else {
        bar.classList.add('is-invalid');
        textEl.textContent = res.reason || 'Select a single straight word to peel.';
      }
      return;
    }

    if (mp && mp.isActive() && mp.status === 'IN_MATCH' && !matchState.simultaneousPlay && matchState.activeSeatIndex !== mp.mySeatIndex) {
      const activeName = matchState.seats[matchState.activeSeatIndex]?.displayName || 'Opponent';
      textEl.textContent = `Waiting for ${activeName}’s turn…`;
      return;
    }
    if (matchState.activeIsAi && !matchState.simultaneousPlay) {
      textEl.textContent = 'AI is evaluating board plays in WebAssembly…';
      return;
    }
    if (!draftPlacements.length) {
      textEl.textContent = matchState.itemMode?.overwriteArmed
        ? 'Tile Stacker armed! Select a rack tile and click an existing board tile or empty square.'
        : 'Tap a rack tile then a square, drag tiles onto the board, or click a square and type.';
      return;
    }

    if (isLiveMultiplayerGuest()) {
      lastPreviewValid = true;
      bar.classList.add('is-valid');
      textEl.textContent = `Drafting ${draftPlacements.length} tile(s) — click Play to submit to host.`;
      return;
    }

    const res = callJson(wasm.previewSeatMove, localSeatIndex(), JSON.stringify(blankExchanges.length ? draftedPlay() : draftPlacements));
    if (res.valid) {
      lastPreviewValid = true;
      lastPreviewScore = res.totalScore;
      bar.classList.add('is-valid');
      const wordList = (res.words || []).map((w) => `${w.word} (${w.score})`).join(' + ');
      const bingo = res.fullRackBonus > 0 ? ` + Full-Rack Bonus (${res.fullRackBonus})` : '';
      textEl.textContent = `${wordList}${bingo}`;
      scoreEl.textContent = `+${res.totalScore} pts`;
      scoreEl.classList.remove('hidden');
    } else {
      bar.classList.add('is-invalid');
      textEl.textContent = res.reason || 'Invalid placement';
    }
  }

  function updateActionButtons() {
    const human = canHumanAct();
    const fam = matchState.modeFamily;
    const isGridlock = fam === 'GRIDLOCK';
    const isBoardClear = fam === 'DAILY_BOARD_CLEAR';
    const isPuzzle = fam === 'DAILY_PUZZLE';
    const isBlitz = fam === 'SPEED_BLITZ';
    const isCoop = matchState.special?.kind === 'COOP_CROSSWORD';
    const isGrowing = fam === 'GROWING_BOARD';

    const playBtn = el('btn-play');
    playBtn.classList.toggle('hidden', isGridlock);
    playBtn.disabled = !(human && lastPreviewValid && !swapMode && !giftMode);
    if (isBoardClear) {
      playBtn.textContent = lastPreviewValid ? `Peel (+${lastPreviewScore})` : 'Peel';
    } else if (isPuzzle) {
      playBtn.textContent = lastPreviewValid ? `Submit (+${lastPreviewScore})` : 'Submit';
    } else {
      playBtn.textContent = lastPreviewValid && lastPreviewScore > 0 ? `Play Word (+${lastPreviewScore})` : 'Play';
    }

    const dirBtn = el('btn-dir-toggle');
    if (dirBtn) {
      dirBtn.classList.toggle('hidden', isGridlock || isBoardClear);
      dirBtn.textContent = cursor?.dir === 'V' ? 'Dir: ↓' : 'Dir: →';
    }

    el('btn-recall').classList.toggle('hidden', isGridlock);
    el('btn-recall').disabled = !(human && (draftPlacements.length > 0 || blankExchanges.length > 0 || peelSelectedCoords.length > 0));

    el('btn-sort').classList.toggle('hidden', isGridlock || isBoardClear || isMultiplayerGuest());
    el('btn-sort').disabled = !human;

    const hintSupported = ['STANDARD', 'DAILY_MATCH', 'DUPLICATE', 'SPECIAL', 'ITEM_MODE', 'FREE_FOR_ALL', 'GROWING_BOARD', 'CLEAR_BAG', 'SPEED_BLITZ', 'DAILY_BRIDGE'].includes(fam) && !isMultiplayerGuest();
    el('btn-hint').classList.toggle('hidden', !hintSupported);
    el('btn-hint').disabled = !(human && !swapMode && !giftMode);

    const hideSwap = isGridlock || isBoardClear || isPuzzle || fam === 'DUPLICATE';
    const swapBtn = el('btn-swap');
    swapBtn.classList.toggle('hidden', hideSwap);
    if (isBlitz) {
      swapBtn.classList.remove('btn-circle-tonal');
      swapBtn.classList.add('btn-tonal-action');
      swapBtn.textContent = 'Dump (-8s)';
      swapBtn.title = 'Dump rack (-8s)';
      swapBtn.disabled = !human;
    } else {
      swapBtn.classList.add('btn-circle-tonal');
      swapBtn.classList.remove('btn-tonal-action');
      swapBtn.textContent = '⇄';
      swapBtn.title = 'Swap rack tiles';
      const growingAllow = isGrowing ? Boolean(matchState.growing?.canSwap) : true;
      const ffaCd = fam === 'FREE_FOR_ALL' ? (matchState.ffa?.swapCooldownMs || 0) <= 0 : true;
      const canSwap = human && growingAllow && ffaCd && matchState.remainingBagCount >= matchState.minBagSizeForSwap;
      swapBtn.disabled = !canSwap;
    }

    const hidePass = isGridlock || isBoardClear || isPuzzle || isBlitz || fam === 'CLEAR_BAG' || fam === 'DAILY_BRIDGE' || fam === 'FREE_FOR_ALL' || isGrowing;
    el('btn-pass').classList.toggle('hidden', hidePass);
    el('btn-pass').disabled = !(human && !swapMode && !giftMode);

    // Extra mode button (Co-op Gift / Puzzle Reveal / Submit Gridlock or Board Clear / Standard Challenge)
    const extraBtn = el('btn-mode-extra');
    if (isCoop) {
      extraBtn.classList.remove('hidden');
      extraBtn.textContent = `Gift Tile (${matchState.special?.giftsForViewer || 0})`;
      extraBtn.disabled = !(human && !matchState.special?.giftedThisTurn && (matchState.special?.giftsForViewer || 0) > 0);
    } else if (isPuzzle) {
      extraBtn.classList.remove('hidden');
      extraBtn.textContent = 'Reveal Optimal';
      extraBtn.disabled = Boolean(matchState.dailyPuzzle?.revealed);
    } else if (isGridlock || isBoardClear) {
      extraBtn.classList.remove('hidden');
      extraBtn.textContent = 'Submit Score';
      extraBtn.disabled = matchState.status === 'FINISHED';
    } else if (matchState.pendingChallenge?.canChallenge) {
      extraBtn.classList.remove('hidden');
      extraBtn.textContent = 'Challenge Play';
      extraBtn.disabled = !(human && !swapMode);
    } else {
      extraBtn.classList.add('hidden');
    }

    const canUndo = (isGridlock && matchState.gridlock?.canUndo) || (isBoardClear && matchState.boardClear?.canUndo);
    el('btn-mode-undo').classList.toggle('hidden', !(isGridlock || isBoardClear));
    el('btn-mode-undo').disabled = !canUndo;

    const showReset = ['DAILY_PUZZLE', 'DAILY_BOARD_CLEAR', 'DAILY_BRIDGE', 'GRIDLOCK', 'CLEAR_BAG'].includes(fam);
    el('btn-mode-reset').classList.toggle('hidden', !showReset);
    el('btn-mode-reset').disabled = false;

    const hideResign = isGridlock || isBoardClear || isPuzzle;
    el('btn-resign').classList.toggle('hidden', hideResign);
    el('btn-resign').disabled = !human;
    const hideReplayExport = !isReplayExportableMode(fam) || isMultiplayerGuest();
    el('btn-export-replay-html')?.classList.toggle('hidden', hideReplayExport);
    el('btn-export-replay-json')?.classList.toggle('hidden', hideReplayExport);
    document.querySelector('#match-overflow-menu .m3-menu-divider')?.classList.toggle('hidden', hideResign);

    const strip = document.querySelector('.board-controls-strip');
    if (strip) {
      const anyVisible = Array.from(strip.children).some((c) => !c.classList.contains('hidden'));
      strip.classList.toggle('hidden', !anyVisible);
    }
  }

  function recallDraft() {
    clearDraft();
    peelSelectedCoords = [];
    selectedRackTileId = null;
    renderAll();
  }

  async function dispatchAction(actionObj) {
    if (isLiveMultiplayerGuest()) {
      const res = await mp.sendGuestAction(actionObj);
      if (!res.ok) setCommentary('Multiplayer', res.error);
      return;
    }
    if (hasLostHostedMatch()) {
      setCommentary('Multiplayer', 'You are no longer connected to this match.');
      return;
    }

    const prevSeat = matchState?.activeSeatIndex;
    const isDraftAction = actionObj?.type === 'DRAFT_PICK' || actionObj?.type === 'DRAFT_AUTO';
    const seatIdx = isLiveMultiplayerHost()
      ? localSeatIndex()
      : (isDraftAction && matchState?.special?.pendingDraftSeatIndex != null
        ? matchState.special.pendingDraftSeatIndex
        : -1);
    const res = callJson(wasm.applySeatAction, seatIdx, JSON.stringify(actionObj));
    if (!res.ok) {
      setCommentary(null, res.error || 'Action could not be applied.');
      return;
    }

    if (isLiveMultiplayerHost()) {
      journalStep({ kind: 'ACTION', seatIndex: seatIdx, action: actionObj }, res);
      saveHostedRoom();
      clearDraft();
      swapMode = false;
      giftMode = false;
      swapSelectedIds.clear();
      cursor = null;
      await mp.broadcastAllSeatStates(res.message || null);
      maybeRunAiTurn();
      ensureTickerRunning();
      return;
    }

    matchState = res.state;
    if (activeMatchJournal) {
      journalStep({ kind: 'ACTION', seatIndex: seatIdx, action: actionObj }, res);
      updateActiveMatchJournalSummary(matchState);
    }
    clearDraft();
    peelSelectedCoords = [];
    selectedRackTileId = null;
    cursor = null;
    swapMode = false;
    giftMode = false;
    swapSelectedIds.clear();
    if (res.message) setCommentary(null, res.message);
    renderAll();
    maybePromptHandoff(prevSeat);
    maybeRunAiTurn();
    ensureTickerRunning();
  }

  function commitPlay() {
    if (!canHumanAct() || !lastPreviewValid) return;
    if (matchState.modeFamily === 'DAILY_BOARD_CLEAR') {
      dispatchAction({ type: 'PEEL', coords: peelSelectedCoords });
      return;
    }
    dispatchAction({ type: 'PLAY', ...draftedPlay() });
  }

  function confirmSwap() {
    if (!canHumanAct() || swapSelectedIds.size === 0) return;
    dispatchAction({ type: 'SWAP', tileIds: Array.from(swapSelectedIds) });
  }

  function requestHint() {
    if (!canHumanAct() || isLiveMultiplayerGuest()) return;
    el('btn-hint').disabled = true;
    setTimeout(() => {
      const res = callJson(wasm.suggestSeatHint, isLiveMultiplayerHost() ? localSeatIndex() : -1, 900);
      if (res.ok && res.found && Array.isArray(res.placements)) {
        clearDraft();
        blankExchanges = (res.blankExchanges || []).map((ex) => ({
          ...ex,
          blankId: matchState.board.tiles.find((t) => t.x === ex.x && t.y === ex.y)?.tileId
        }));
        matchState = keepBlankExchanges(matchState);
        draftPlacements = res.placements.map((p) => ({
          x: p.x,
          y: p.y,
          tileId: p.tileId,
          blank: p.blank || ''
        }));
        setCommentary('Coach Hint', `Try ${(res.words || []).join(' + ')} for +${res.score} pts.`);
        renderAll();
      } else {
        setCommentary('Coach Hint', res.reason || 'No legal word found with this rack.');
        updateActionButtons();
      }
    }, 20);
  }

  function cycleSortRack() {
    if (!canHumanAct() || isLiveMultiplayerGuest()) return;
    const sortModes = catalogSortModes();
    const mode = sortModes[sortModeIndex % sortModes.length];
    sortModeIndex = (sortModeIndex + 1) % sortModes.length;
    const res = callJson(wasm.sortSeatRack, isLiveMultiplayerHost() ? localSeatIndex() : -1, mode.id);
    if (res.ok) {
      matchState = keepBlankExchanges(res.state);
      journalStep(res.step);
      if (isLiveMultiplayerHost()) saveHostedRoom();
      else updateActiveMatchJournalSummary(matchState);
      const next = sortModes[sortModeIndex % sortModes.length];
      el('btn-sort').textContent = next.label;
      renderRack();
    }
  }

  // More than one person plays on this device, whether or not computer players are seated too.
  // Someone who just resigned still has to hand the device over.
  function isDeviceShared(prevSeat = null) {
    if (mp && mp.isActive()) return false;
    const humans = (matchState?.seats || []).filter((s) => s.kind === 'HUMAN');
    return humans.length > 1 && humans.filter((s) => !s.resigned || s.seatIndex === prevSeat).length > 1;
  }

  function maybePromptHandoff(prevSeat) {
    if (mp && mp.isActive()) return;
    if (!matchState || matchState.status !== 'IN_PROGRESS') return;
    if (matchState.activeSeatIndex === prevSeat) return;
    if (!isDeviceShared(prevSeat)) return;
    const nextSeat = matchState.seats[matchState.activeSeatIndex];
    if (!nextSeat || nextSeat.kind !== 'HUMAN') return;
    el('handoff-title').textContent = `Pass to ${nextSeat.displayName}`;
    el('handoff-subtitle').textContent = 'Hand over the device before revealing the next rack.';
    openModal('modal-handoff', el('btn-handoff-reveal'));
  }

  function maybeRunAiTurn() {
    if (isMultiplayerGuest()) return;
    if (!matchState || matchState.status !== 'IN_PROGRESS' || aiBusy) return;
    if (matchState.simultaneousPlay) return;

    const specialAiDraft = matchState.special?.awaitingDraftPick &&
      matchState.seats[matchState.special.pendingDraftSeatIndex]?.kind === 'AI';
    if (!matchState.activeIsAi && !specialAiDraft) return;

    aiBusy = true;
    updateActionButtons();
    refreshPreview();

    setTimeout(async () => {
      const res = callJson(wasm.computeAiTurn, 1100);
      aiBusy = false;
      if (res.ok && res.state) {
        const latestTurn = res.state.history?.[0];
        const appliedAction = latestTurn?.action || res.decisionKind;
        let msg;
        if (res.decisionKind === 'CHALLENGE') {
          msg = `${res.speaker}: ${res.rationale}`;
        } else if (appliedAction === 'PLAY' && res.words?.length) {
          msg = `${res.speaker}: Played ${res.words.join(', ')} for +${res.score} pts.`;
        } else if (appliedAction === 'SWAP') {
          msg = `${res.speaker}: Swapped tiles.${res.rationale ? ` (${res.rationale})` : ''}`;
        } else if (appliedAction === 'PASS') {
          msg = `${res.speaker}: Passed turn.`;
        } else {
          msg = res.rationale || `${res.speaker}: ${appliedAction}`;
        }
        if (isLiveMultiplayerHost()) {
          journalStep({ kind: 'AI_TURN', budgetMs: 1100 }, res);
          saveHostedRoom();
          await mp.broadcastAllSeatStates(msg);
        } else {
          const aiSeat = matchState?.activeSeatIndex;
          matchState = res.state;
          if (activeMatchJournal) {
            journalStep({ kind: 'AI_TURN', budgetMs: 1100 }, res);
            updateActiveMatchJournalSummary(matchState);
          }
          setCommentary(res.speaker, msg);
          renderAll();
          maybePromptHandoff(aiSeat);
        }
        maybeRunAiTurn();
        ensureTickerRunning();
      } else {
        renderAll();
      }
    }, 200);
  }

  // ---- Modals (Blank, Bag, Inspect) ----
  function openBlankPicker() {
    const grid = el('blank-grid');
    grid.textContent = '';
    for (const sym of matchState.blankChoices) {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'blank-choice-btn';
      btn.textContent = sym;
      btn.addEventListener('click', () => {
        closeModal('modal-blank');
        if (pendingBlankPlacement) {
          const { tileId, x, y } = pendingBlankPlacement;
          pendingBlankPlacement = null;
          placeTileAt(tileId, x, y, sym);
        }
      });
      grid.appendChild(btn);
    }
    openModal('modal-blank');
  }

  function openBagModal() {
    if (!matchState) return;
    if (isMultiplayerGuest()) {
      const summary = el('bag-summary');
      summary.textContent = '';
      summary.appendChild(makeChip(`Remaining Tiles in Bag: ${matchState.remainingBagCount}`, 'accent'));
      const grid = el('bag-grid');
      grid.textContent = '';
      if (matchState.itemMode?.bagRevealed && Array.isArray(matchState.itemMode.revealedBagTiles)) {
        summary.appendChild(makeChip('🔍 Bag X-Ray Revealed', 'gold'));
        for (const entry of matchState.itemMode.revealedBagTiles) {
          const cell = document.createElement('div');
          cell.className = 'bag-cell';
          const sym = document.createElement('div');
          sym.className = 'bag-cell-sym';
          sym.textContent = entry.symbol;
          const cnt = document.createElement('div');
          cnt.className = 'bag-cell-cnt';
          cnt.textContent = `×${entry.count}`;
          cell.appendChild(sym);
          cell.appendChild(cnt);
          grid.appendChild(cell);
        }
      } else {
        const p = document.createElement('p');
        p.className = 'muted';
        p.style.gridColumn = '1 / -1';
        p.textContent = 'Detailed unseen breakdown is kept authoritative on the room host.';
        grid.appendChild(p);
      }
      openModal('modal-bag');
      return;
    }
    const data = typeof wasm.getBagTrackerForSeat === 'function'
      ? callJson(wasm.getBagTrackerForSeat, localSeatIndex())
      : callJson(wasm.getBagTracker);
    if (!data.ok) return;

    const summary = el('bag-summary');
    summary.textContent = '';
    for (const s of [
      `Bag: ${data.bagCount}`,
      `Unseen Total: ${data.totalUnseen}`,
      `Vowels: ${data.vowelCount}`,
      `Consonants: ${data.consonantCount}`,
      `Blanks: ${data.blankCount}`
    ]) {
      const pill = document.createElement('span');
      pill.className = 'pill';
      pill.textContent = s;
      summary.appendChild(pill);
    }

    const grid = el('bag-grid');
    grid.textContent = '';
    for (const entry of data.entries) {
      const cell = document.createElement('div');
      cell.className = 'bag-cell';
      if (entry.remaining === 0) cell.classList.add('empty');
      const sym = document.createElement('div');
      sym.className = 'bag-cell-sym';
      sym.textContent = entry.symbol;
      const cnt = document.createElement('div');
      cnt.className = 'bag-cell-cnt';
      cnt.textContent = `${entry.remaining}/${entry.total}`;
      cell.appendChild(sym);
      cell.appendChild(cnt);
      grid.appendChild(cell);
    }
    openModal('modal-bag');
  }

  function openTileInspector(x, y) {
    const data = callJson(wasm.inspectSquare, x, y);
    if (!data.ok || !data.hasTile) return;
    const body = el('inspect-body');
    body.textContent = '';

    const head = document.createElement('p');
    head.style.margin = '0 0 8px';
    const ptsLabel = data.isBlank ? '0 pts (blank)' : `${data.points} pts`;
    head.textContent = `Tile "${data.symbol}" (${ptsLabel}) · Played by ${data.placedByName} on Turn ${data.placedOnTurn}`;
    body.appendChild(head);

    for (const w of data.words || []) {
      const box = document.createElement('div');
      box.className = 'inspect-formula';
      const strong = document.createElement('strong');
      strong.textContent = `${w.word} — ${w.score} pts`;
      const formula = document.createElement('div');
      formula.className = 'muted';
      formula.textContent = w.formula;
      box.appendChild(strong);
      box.appendChild(formula);
      body.appendChild(box);
    }
    openModal('modal-inspect');
  }

  // ---- Multiplayer UI Wiring ----
  let selectedMpTransport = 'RELAY';

  function setMpTransportTab(transport) {
    const next = transport === 'WEBRTC' || transport === 'LOCAL_TAB' ? transport : 'RELAY';
    selectedMpTransport = next;
    const tabs = [
      { id: 'mp-tab-relay', mode: 'RELAY' },
      { id: 'mp-tab-webrtc', mode: 'WEBRTC' },
      { id: 'mp-tab-local', mode: 'LOCAL_TAB' }
    ];
    for (const t of tabs) {
      const btn = el(t.id);
      if (!btn) continue;
      const active = t.mode === next;
      btn.classList.toggle('active', active);
      btn.setAttribute('aria-selected', active ? 'true' : 'false');
    }

    el('mp-relay-url-field')?.classList.toggle('hidden', next !== 'RELAY');
    el('mp-join-code-wrap')?.classList.toggle('hidden', next === 'WEBRTC');
    el('mp-webrtc-join-wrap')?.classList.toggle('hidden', next !== 'WEBRTC');

    const hostDesc = el('mp-host-desc');
    const hostBtn = el('btn-mp-host');
    const joinDesc = el('mp-join-desc');
    const joinBtn = el('btn-mp-join');
    const privacyNote = el('mp-join-privacy-note');

    if (next === 'WEBRTC') {
      if (hostDesc) hostDesc.textContent = 'Host directly browser-to-browser with no relay server. Exchange a compact CWW1: invite & reply code with each guest (up to 4 players).';
      if (hostBtn) hostBtn.textContent = 'Host Direct P2P Room';
      if (joinDesc) joinDesc.textContent = 'Paste the host’s CWW1: invite code to generate your reply code, then send it back to connect directly.';
      if (privacyNote) privacyNote.textContent = 'Direct WebRTC DataChannels use DTLS encryption plus automatic Web Crypto E2E encryption. No game data passes through any relay server.';
    } else if (next === 'LOCAL_TAB') {
      if (hostDesc) hostDesc.textContent = 'Host a zero-setup room across tabs in this same browser — great for testing multiplayer or playing on two windows.';
      if (hostBtn) hostBtn.textContent = 'Host Local Tab Room';
      if (joinDesc) joinDesc.textContent = 'Enter the 6-character code from another tab in this browser (or open the ?localroom= invite link in a new tab).';
      if (joinBtn) joinBtn.textContent = 'Join Local Tab Room';
      if (privacyNote) privacyNote.textContent = 'Local Tab rooms run entirely inside your browser via BroadcastChannel with host-authoritative rack privacy.';
    } else {
      if (hostDesc) hostDesc.textContent = 'Run the authoritative Wasm game engine in your browser and share a room code or invite link for up to 4 players.';
      if (hostBtn) hostBtn.textContent = 'Host New Room';
      if (joinDesc) joinDesc.textContent = 'Enter the 6-character code from the host (or open their invite link directly).';
      if (joinBtn) joinBtn.textContent = 'Join Room';
      if (privacyNote) privacyNote.textContent = 'Each player only receives their own rack & items from the host. End-to-end Web Crypto encryption activates automatically over HTTPS.';
    }
  }

  // A guest's seat token per room. The tab's own copy comes first, so two local tabs in one room keep their
  // own seats; the shared copy covers a tab that was closed and opened again from the invite link.
  const seatTokenStore = {
    get: (roomCode) => {
      for (const area of ['sessionStorage', 'localStorage']) {
        if (area === 'localStorage' && mp?.transportMode === 'LOCAL_TAB') continue;
        try {
          const saved = JSON.parse(window[area].getItem(STORAGE_ROOM_SEAT) || 'null');
          if (saved?.roomCode === roomCode && saved.seatToken) return saved.seatToken;
        } catch {}
      }
      return null;
    },
    set: (roomCode, seatToken) => {
      for (const area of ['sessionStorage', 'localStorage']) {
        if (area === 'localStorage' && mp?.transportMode === 'LOCAL_TAB') continue;
        try {
          window[area].setItem(STORAGE_ROOM_SEAT, JSON.stringify({ roomCode, seatToken }));
        } catch {}
      }
    }
  };

  function handleLostHostedMatch(roomCode) {
    clearDraft();
    const joinCode = el('mp-join-code');
    if (roomCode && joinCode && matchState?.status === 'IN_PROGRESS') {
      joinCode.value = roomCode;
      setCommentary('Multiplayer', `Connection lost. Open Multiplayer and join room ${roomCode} again to take your seat back.`);
    } else {
      setCommentary('Multiplayer', 'You have left this match.');
    }
    renderAll();
  }

  function openRoomLobby() {
    renderMultiplayerModal();
    openModal('modal-multiplayer');
  }

  /** The rules a room plays: a mode, plus the board preset or the Shifty options that go with it. */
  function roomMatchRules(gameMode, presetId) {
    const isShifty = gameMode === 'SHIFTY';
    const rule = gameMode === 'STANDARD' ? findRulesetById(presetId) : null;
    const lines = el('mp-shifty-lines') ? Boolean(el('mp-shifty-lines').checked) : true;
    const rings = el('mp-shifty-rings') ? Boolean(el('mp-shifty-rings').checked) : false;
    return {
      gameMode,
      preset: isShifty ? 'SHIFTY_BOARD' : (presetId || 'STANDARD'),
      customRuleset: rule?.isCustom ? JSON.stringify(rule) : undefined,
      shiftyOverrideActive: isShifty,
      ...(isShifty ? {
        boardSize: Number(el('mp-shifty-size')?.value) || 11,
        shiftyIntervalTurns: Number(el('mp-shifty-interval')?.value) || 3,
        shiftyLineShiftsEnabled: lines || !rings,
        shiftyRingRotationEnabled: rings,
        shiftyRingCenterOnly: false
      } : { boardSize: 11 })
    };
  }

  function initMultiplayer() {
    if (typeof window.CwMultiplayerManager !== 'function') return;
    mp = new window.CwMultiplayerManager({
      seatTokenStore,
      onStatusChange: (st) => {
        rememberRoomInTab();
        if (st.status === 'DISCONNECTED') {
          roomWaitShown = '';
          // After a connection that never came back, the room may still be there to return to.
          if (st.detail !== 'Disconnected from room.') forgetRoom(st.role === 'HOST' || st.detail === 'Left room');
          const boardWasRooms = matchIsFromRoom;
          matchIsFromRoom = false;
          if (matchIsHosted) handleLostHostedMatch(st.roomCode);
          else if (boardWasRooms && matchState?.status === 'FINISHED') renderAll();
        }
        const pill = el('mp-status-pill');
        const sidePanel = el('mp-room-panel');
        if (st.status === 'DISCONNECTED') {
          pill.classList.add('hidden');
          sidePanel.classList.add('hidden');
        } else {
          const roleLbl = st.role === 'HOST' ? 'Host' : `Seat ${(st.mySeatIndex || 0) + 1}`;
          const transportTag = st.transportMode === 'WEBRTC'
            ? 'Direct P2P'
            : st.transportMode === 'LOCAL_TAB'
              ? 'Local Tabs'
              : 'Live WebSocket Relay';
          const waiting = st.reconnecting ? 'Reconnecting…' : st.hostAway ? 'Waiting for the host…' : '';
          pill.textContent = `Room ${st.roomCode || '…'} · ${waiting || roleLbl}`;
          pill.classList.toggle('is-waiting', Boolean(waiting));
          if (waiting !== roomWaitShown) {
            // The buttons and the hint below the board follow the connection too.
            roomWaitShown = waiting;
            if (st.detail) announceToScreenReader(st.detail);
            if (matchState && matchIsFromRoom) {
              updateActionButtons();
              refreshPreview();
            }
          }
          pill.classList.remove('hidden');
          sidePanel.classList.remove('hidden');
          el('mp-panel-code').textContent = st.roomCode || '';
          el('mp-panel-meta').textContent = st.encrypted
            ? st.encryptionStatus === 'dtls'
              ? `🔒 Direct P2P (WebRTC DTLS) · ${roleLbl}`
              : `🔒 ${transportTag} · E2E (${st.safetyCode}) · ${roleLbl}`
            : `${transportTag} · ${roleLbl}`;
          const copyInline = el('btn-mp-copy-inline');
          if (copyInline) copyInline.classList.toggle('hidden', st.transportMode === 'WEBRTC');
        }
        renderMultiplayerModal();
      },
      onLobbyUpdate: () => {
        renderMultiplayerModal();
        saveHostedRoom();
      },
      onHostStartMatch: async (fullConfig) => {
        return await startModeSession(fullConfig, true);
      },
      onHostGetSeatState: (seatIndex) => {
        const res = callJson(wasm.getStateForSeat, seatIndex);
        return res.ok ? res.state : null;
      },
      onHostSeatAction: async (seatIndex, actionObj) => {
        const res = callJson(wasm.applySeatAction, seatIndex, JSON.stringify(actionObj));
        if (res.ok) {
          journalStep({ kind: 'ACTION', seatIndex, action: actionObj }, res);
          saveHostedRoom();
        }
        return res;
      },
      onMatchStarted: ({ state }) => {
        // A room's match belongs to its host; stop journaling whatever was being played here.
        activeMatchJournal = null;
        matchIsFromRoom = true;
        closeModal('modal-multiplayer');
        setActiveScreen('match');
        el('board-loading').classList.add('hidden');
        if (state) {
          matchState = state;
          matchIsHosted = isLiveMultiplayerGuest();
          clearTransientTurnUi();
          renderAll();
          maybeRunAiTurn();
          ensureTickerRunning();
        }
      },
      onBackToLobby: () => {
        hostedMatchJournal = null;
        saveHostedRoom();
        // The finished board stays behind the lobby, with a button that reopens it.
        if (matchState?.status === 'FINISHED') renderAll();
        openRoomLobby();
      },
      onStateSync: (state, message) => {
        el('board-loading').classList.add('hidden');
        const prevState = matchState;
        const turnAdvanced = prevState && state && (
          prevState.turnNumber !== state.turnNumber ||
          prevState.activeSeatIndex !== state.activeSeatIndex
        );
        if (isLiveMultiplayerGuest()) {
          if (turnAdvanced && !state?.simultaneousPlay) {
            clearDraft();
            swapMode = false;
            giftMode = false;
            swapSelectedIds.clear();
          } else {
            // Prune swap selections that are no longer on our rack (e.g. after guest SWAP succeeded)
            const rackIds = new Set((state?.rack || []).map((t) => t.id));
            for (const id of Array.from(swapSelectedIds)) {
              if (!rackIds.has(id)) swapSelectedIds.delete(id);
            }
            if (swapMode && swapSelectedIds.size === 0) swapMode = false;
          }
        }
        if (state) state = keepBlankExchanges(state);
        // Prune conflicting draft placements if real-time board changed
        if (draftPlacements.length && state?.board?.tiles) {
          const occ = new Set(state.board.tiles.map((t) => `${t.x},${t.y}`));
          const rackIds = new Set((state.rack || []).map((t) => t.id));
          draftPlacements = draftPlacements.filter((d) => !occ.has(`${d.x},${d.y}`) && rackIds.has(d.tileId));
        }
        matchState = state;
        matchIsHosted = isLiveMultiplayerGuest();
        if (message) setCommentary('Room Update', message);
        renderAll();
        if (isLiveMultiplayerHost()) {
          maybeRunAiTurn();
          ensureTickerRunning();
        }
      },
      onChat: (entry) => {
        appendChatMessage(entry);
      },
      onReaction: (ev) => {
        showReactionToast(`${ev.emoji} ${ev.sender}: ${ev.label}`);
      },
      onError: (msg) => {
        const box = el('mp-error-box');
        if (box) {
          box.textContent = msg;
          box.classList.remove('hidden');
        }
        setCommentary('Multiplayer', msg);
      }
    });
  }

  function appendChatMessage(entry) {
    const list = el('mp-chat-list');
    if (!list) return;
    const row = document.createElement('div');
    // What players write to each other stays as they wrote it.
    if (!entry.system && entry.sender !== 'Room') row.setAttribute('translate', 'no');
    const strong = document.createElement('strong');
    strong.textContent = `${entry.sender}: `;
    const span = document.createElement('span');
    span.textContent = entry.text;
    row.appendChild(strong);
    row.appendChild(span);
    list.appendChild(row);
    list.scrollTop = list.scrollHeight;
  }

  function renderMultiplayerModal() {
    if (!mp) return;
    const inRoom = mp.isActive();
    el('mp-setup-view').classList.toggle('hidden', inRoom);
    el('mp-lobby-view').classList.toggle('hidden', !inRoom);
    if (!inRoom) return;

    const view = mp.getLobbyView();
    const isWebRtc = view.transportMode === 'WEBRTC';
    const isLocalTab = view.transportMode === 'LOCAL_TAB';
    const isHost = view.role === 'HOST';

    el('mp-lobby-code').textContent = view.roomCode || '------';
    const codeLabel = el('mp-lobby-code-label');
    if (codeLabel) {
      codeLabel.textContent = isWebRtc ? 'Direct P2P Room' : isLocalTab ? 'Local Tab Room' : 'Room Code';
    }
    el('btn-mp-copy-link')?.classList.toggle('hidden', isWebRtc);

    const transportPrefix = isWebRtc
      ? 'Direct P2P (WebRTC)'
      : isLocalTab
        ? 'Local Tabs (Same Browser)'
        : 'WebSocket Relay';

    el('mp-security-row').textContent = view.encrypted
      ? view.encryptionStatus === 'dtls'
        ? `🔒 ${transportPrefix} · DTLS Encrypted DataChannel · Per-seat rack privacy active.`
        : `🔒 ${transportPrefix} · End-to-End Encrypted (ECDH P-256 + AES-256-GCM) · Safety Code: ${view.safetyCode}`
      : view.encryptionStatus === 'mixed'
        ? '⚠ Partially encrypted room — waiting for all players to finish key exchange.'
        : view.encryptionStatus === 'pending'
          ? `⏳ ${transportPrefix} · Establishing End-to-End Encryption (ECDH P-256 + AES-256-GCM)…`
          : `Connected via ${transportPrefix} · Per-seat rack privacy active (opponents never receive your rack).`;

    // Direct P2P WebRTC Handshake Controls
    const rtcPanel = el('mp-webrtc-handshake-panel');
    if (rtcPanel) {
      rtcPanel.classList.toggle('hidden', !isWebRtc);
      el('mp-webrtc-host-panel')?.classList.toggle('hidden', !(isWebRtc && isHost));
      el('mp-webrtc-guest-panel')?.classList.toggle('hidden', !(isWebRtc && !isHost));
      if (isWebRtc && isHost) {
        const inviteBox = el('mp-webrtc-host-invite');
        if (inviteBox) inviteBox.value = view.activeInviteCode || '';
        const newInviteBtn = el('btn-mp-webrtc-new-invite');
        if (newInviteBtn) {
          const humansCount = view.seats.filter((s) => s.kind === 'HUMAN').length;
          newInviteBtn.disabled = humansCount >= 4;
        }
      } else if (isWebRtc && !isHost) {
        const replyBox = el('mp-webrtc-guest-reply');
        if (replyBox) replyBox.value = view.activeReplyCode || '';
        const statusEl = el('mp-webrtc-guest-status');
        if (statusEl) {
          statusEl.textContent = view.webrtcConnected
            ? '✓ Connected directly to host via WebRTC P2P!'
            : 'Send this reply code back to the host. You will connect automatically once the host pastes it.';
        }
      }
    }

    el('mp-host-controls').classList.toggle('hidden', !isHost);
    el('mp-guest-summary').classList.toggle('hidden', isHost);
    el('btn-mp-start').classList.toggle('hidden', !isHost);
    el('btn-mp-ready').classList.toggle('hidden', isHost || (isWebRtc && !view.webrtcConnected));

    if (isHost) {
      const lobbyModeId = normalizeModeId(view.matchConfig.gameMode);
      if (catalogMode(lobbyModeId)?.isInDevelopment && !showMpInDevModes) {
        showMpInDevModes = true;
        refreshMultiplayerModeSelects(el('mp-host-mode')?.value, lobbyModeId);
      }
      el('mp-lobby-mode').value = lobbyModeId;
      const lobbyUsesPresets = Boolean(catalogMode(lobbyModeId)?.usesPresets);
      el('mp-lobby-preset-field')?.classList.toggle('hidden', !lobbyUsesPresets);
      if (lobbyUsesPresets && el('mp-lobby-preset')) el('mp-lobby-preset').value = view.matchConfig.preset;
      el('mp-lobby-bots').value = String(view.aiFillCount || 0);
      el('btn-mp-start').disabled = !view.canStart;
      el('btn-mp-start').textContent = view.status === 'IN_MATCH' ? 'Restart Match' : 'Start Match';
    } else {
      const guestModeDesc = catalogMode(view.matchConfig.gameMode);
      const guestModeName = guestModeDesc?.title || normalizeModeId(view.matchConfig.gameMode).replace(/_/g, ' ');
      el('mp-guest-summary').textContent = isWebRtc && !view.webrtcConnected
        ? 'Waiting for host to accept your reply code…'
        : `Host selected: ${guestModeName} · ${(view.matchConfig.language || 'en').toUpperCase()}`;
      el('btn-mp-ready').textContent = view.guestReady ? '✓ Ready (Click to Unready)' : 'Mark Ready';
    }

    el('mp-seat-count').textContent = `${view.seats.length} / 4`;
    const roster = el('mp-roster-list');
    roster.textContent = '';
    for (const seat of view.seats) {
      const row = document.createElement('div');
      row.className = 'mp-seat-row';

      const left = document.createElement('div');
      const badge = seat.isHost ? '👑 Host' : seat.kind === 'AI' ? '🤖 AI Bot' : 'Human';
      left.textContent = `Seat ${seat.seatIndex + 1}: ${seat.displayName} · ${badge}`;

      const right = document.createElement('div');
      right.style.display = 'flex';
      right.style.alignItems = 'center';
      right.style.gap = '6px';

      const statusPill = document.createElement('span');
      statusPill.className = 'pill';
      statusPill.textContent = seat.ready ? 'Ready' : 'Waiting';
      right.appendChild(statusPill);

      if (isHost && !seat.isHost && seat.kind === 'HUMAN' && seat.peerId) {
        const kick = document.createElement('button');
        kick.type = 'button';
        kick.className = 'btn btn-danger-ghost btn-sm';
        kick.textContent = 'Kick';
        kick.addEventListener('click', () => mp.kickPeer(seat.peerId));
        right.appendChild(kick);
      }

      row.appendChild(left);
      row.appendChild(right);
      roster.appendChild(row);
    }
  }

  async function copyText(text, label) {
    try {
      await navigator.clipboard.writeText(text);
      showReactionToast(`✓ Copied ${label}`);
    } catch {
      window.prompt(translate(`Copy ${label}:`), text);
    }
  }

  // -------------------------------------------------------------------------
  // Ruleset & Custom Board Studio (matches Android RulesetEditorScreen + BonusLayoutStudio + TileRatioEditor)
  // -------------------------------------------------------------------------
  const RE_MIN_DIM = 4;
  const RE_MAX_DIM = 100;
  const RE_MIN_MANUAL_BAG = 12;
  const RE_MAX_MANUAL_BAG = 10000;
  const RE_DEFAULT_DENSITY = Object.freeze({
    dlRatio: 0.107,
    tlRatio: 0.053,
    dwRatio: 0.076,
    twRatio: 0.036
  });

  const RE_BONUS_LABELS = {
    DOUBLE_LETTER: '2L',
    TRIPLE_LETTER: '3L',
    QUADRUPLE_LETTER: '4L',
    DOUBLE_WORD: '2W',
    TRIPLE_WORD: '3W',
    BLOCKED: '■',
    NONE: ''
  };

  const RE_CLOCK_MODE_LABELS = {
    NONE: 'No Clock',
    PER_TURN: 'Per-Turn Timer',
    CHESS_CLOCK: 'Chess Clock'
  };

  const RE_CHALLENGE_LABELS = {
    NONE: 'Strict Automatic',
    DOUBLE_CHALLENGE: 'Double Challenge (Lose Turn)',
    FIVE_POINT_PENALTY: '5-Point Penalty'
  };

  let reState = {
    editingId: null,
    nameManuallyEdited: false,
    width: 15,
    height: 15,
    wrapH: false,
    wrapV: false,
    bonusKind: 'SCALED_CLASSIC',
    geometricPattern: 'RINGS',
    seed: 42,
    density: { ...RE_DEFAULT_DENSITY },
    customOverrides: new Map(), // "x,y" -> BonusSquareType
    previewBonuses: new Map(),  // "x,y" -> BonusSquareType
    previewCounts: { tw: 0, dw: 0, tl: 0, dl: 0, ql: 0, blocked: 0 },
    startZoneSet: new Set(),    // "x,y"
    activeBrush: 'DOUBLE_WORD',
    symmetry: 'FOUR_WAY',
    selectedCoord: { x: 7, y: 7 },
    isPainting: false,
    lastPointerPaintTs: 0,
    undoStack: [],
    redoStack: [],
    ioMode: null,
    autoName: '15×15 Flat Standard (EN)',
    autoBagSize: 100,
    languageCodes: ['en'],
    splitDigraphsInMixedLanguage: true,
    clockMode: 'NONE',
    perTurnSeconds: 60,
    chessTotalMinutes: 25,
    exactChessSeconds: 1500,
    overtimePolicy: 'POINT_PENALTY_PER_MINUTE',
    handicapBlankEnabled: false,
    handicapBlankDeficit: 0,
    shiftyIntervalTurns: 0,
    shiftyLastInterval: 3,
    shiftyLineShiftsEnabled: true,
    shiftyRingRotationEnabled: false,
    shiftyRingCenterOnly: false,
    rackSize: 7,
    fullRackBonus: 50,
    minBagSizeForSwap: 7,
    autoScaleTileBag: true,
    manualBagSize: 100,
    customTileDistribution: null, // null = language default; else Array<{symbol, count, points, isBlank}>
    tileRatioInfo: null,
    activeRatioPreset: 'LANGUAGE_DEFAULT',
    tileStudioOpen: false,
    tileEditPoints: false,
    freePlayHonorRules: false,
    challengePolicy: 'NONE',
    overrideLock: false
  };

  function reCoordKey(x, y) {
    return `${x},${y}`;
  }

  function reColumnLabel(x) {
    let n = x;
    let label = '';
    do {
      label = String.fromCharCode(65 + (n % 26)) + label;
      n = Math.floor(n / 26) - 1;
    } while (n >= 0);
    return label;
  }

  function clampReDim(val, fallback = 15) {
    const n = Number(val);
    if (!Number.isFinite(n)) return fallback;
    return Math.max(RE_MIN_DIM, Math.min(RE_MAX_DIM, Math.round(n)));
  }

  function clampReDensity(next) {
    const cDl = Math.max(0, Math.min(0.40, Number(next.dlRatio) || 0));
    const cTl = Math.max(0, Math.min(0.30, Number(next.tlRatio) || 0));
    const cDw = Math.max(0, Math.min(0.30, Number(next.dwRatio) || 0));
    const cTw = Math.max(0, Math.min(0.25, Number(next.twRatio) || 0));
    const sum = cDl + cTl + cDw + cTw;
    if (sum <= 0.90) {
      return { dlRatio: cDl, tlRatio: cTl, dwRatio: cDw, twRatio: cTw };
    }
    const scale = 0.90 / sum;
    return {
      dlRatio: cDl * scale,
      tlRatio: cTl * scale,
      dwRatio: cDw * scale,
      twRatio: cTw * scale
    };
  }

  function serializeOverridesArray(map) {
    const out = [];
    for (const [key, bonus] of map.entries()) {
      const [xs, ys] = key.split(',');
      const x = Number(xs);
      const y = Number(ys);
      if (Number.isInteger(x) && Number.isInteger(y) && bonus) {
        out.push({ x, y, bonus });
      }
    }
    return out;
  }

  function overridesArrayToMap(arr) {
    const map = new Map();
    if (!Array.isArray(arr)) return map;
    for (const item of arr) {
      if (!item || typeof item !== 'object') continue;
      const x = Number(item.x);
      const y = Number(item.y);
      const bonus = String(item.bonus || item.type || '').trim().toUpperCase();
      if (Number.isInteger(x) && Number.isInteger(y) && bonus) {
        map.set(reCoordKey(x, y), bonus);
      }
    }
    return map;
  }

  function computeFallbackStartZone(width, height) {
    const xs = width % 2 === 1 ? [Math.floor(width / 2)] : [width / 2 - 1, width / 2];
    const ys = height % 2 === 1 ? [Math.floor(height / 2)] : [height / 2 - 1, height / 2];
    const set = new Set();
    for (const x of xs) {
      for (const y of ys) set.add(reCoordKey(x, y));
    }
    return set;
  }

  function computeAndroidAutoScaledBag(width, height) {
    return Math.max(20, Math.min(2500, Math.round(width * height * 0.44)));
  }

  function getLanguageDisplayName(code) {
    const entry = catalog?.languages?.find((l) => l.code === code);
    return entry?.displayName || String(code || 'en').toUpperCase();
  }

  function syncReUndoButtons() {
    const undoBtn = el('btn-re-undo');
    const redoBtn = el('btn-re-redo');
    if (undoBtn) undoBtn.disabled = reState.undoStack.length === 0;
    if (redoBtn) redoBtn.disabled = reState.redoStack.length === 0;
  }

  function pushReUndo() {
    reState.undoStack.push({
      width: reState.width,
      height: reState.height,
      bonusKind: reState.bonusKind,
      overrides: new Map(reState.customOverrides)
    });
    if (reState.undoStack.length > 40) reState.undoStack.shift();
    reState.redoStack = [];
    syncReUndoButtons();
  }

  function snapshotPreviewToCustomOverrides() {
    const next = new Map();
    for (const [k, b] of reState.previewBonuses.entries()) {
      if (b && b !== 'NONE') next.set(k, b);
    }
    for (const sk of reState.startZoneSet) {
      if (!next.has(sk)) next.set(sk, 'NONE');
    }
    reState.customOverrides = next;
    reState.bonusKind = 'CUSTOM';
    if (el('re-bonus-kind')) el('re-bonus-kind').value = 'CUSTOM';
  }

  function promoteToCustomBoardIfNeeded() {
    if (reState.bonusKind !== 'CUSTOM') {
      snapshotPreviewToCustomOverrides();
    }
  }

  function reSymmetryCoords(x, y, w, h, mode) {
    const raw = [[x, y]];
    if (mode === 'HORIZONTAL' || mode === 'FOUR_WAY' || mode === 'EIGHT_WAY') {
      raw.push([w - 1 - x, y]);
    }
    if (mode === 'VERTICAL' || mode === 'FOUR_WAY' || mode === 'EIGHT_WAY') {
      raw.push([x, h - 1 - y]);
    }
    if (mode === 'FOUR_WAY' || mode === 'EIGHT_WAY' || mode === 'ROTATIONAL_180') {
      raw.push([w - 1 - x, h - 1 - y]);
    }
    if (mode === 'EIGHT_WAY' && w === h) {
      raw.push([y, x], [w - 1 - y, x], [y, h - 1 - x], [w - 1 - y, h - 1 - x]);
    }
    const seen = new Set();
    const out = [];
    for (const [cx, cy] of raw) {
      if (cx < 0 || cx >= w || cy < 0 || cy >= h) continue;
      const k = reCoordKey(cx, cy);
      if (!seen.has(k)) {
        seen.add(k);
        out.push([cx, cy]);
      }
    }
    return out;
  }

  function setReError(msg) {
    const errEl = el('re-error');
    if (!errEl) return;
    if (msg) {
      errEl.textContent = msg;
      errEl.classList.remove('hidden');
    } else {
      errEl.textContent = '';
      errEl.classList.add('hidden');
    }
  }

  function renderRePresetsStrip() {
    const strip = el('re-presets-strip');
    if (!strip) return;
    strip.textContent = '';
    const presets = catalog?.presets || [];
    for (const preset of presets) {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 're-chip';
      btn.dataset.rePresetId = preset.id;
      btn.textContent = preset.name;
      btn.addEventListener('click', () => {
        populateEditorFieldsFromRuleset({ ...preset, isCustom: false }, { copyAsNew: true, preservePresetName: true });
      });
      strip.appendChild(btn);
    }
  }

  function renderReLanguagesGrid() {
    const grid = el('re-languages-grid');
    if (!grid) return;
    grid.textContent = '';
    const langs = catalog?.languages?.length
      ? catalog.languages
      : [{ code: 'en', displayName: 'English' }];
    const selectedSet = new Set(reState.languageCodes);
    for (const lang of langs) {
      const btn = document.createElement('button');
      btn.type = 'button';
      const chosen = selectedSet.has(lang.code);
      btn.className = `re-chip${chosen ? ' active' : ''}`;
      btn.dataset.reLang = lang.code;
      btn.setAttribute('aria-pressed', String(chosen));
      btn.textContent = lang.displayName;
      btn.addEventListener('click', () => {
        const next = new Set(reState.languageCodes);
        if (next.has(lang.code)) {
          if (next.size > 1) next.delete(lang.code);
        } else {
          next.add(lang.code);
        }
        reState.languageCodes = Array.from(next);
        renderReLanguagesGrid();
        refreshRulesetBoardPreview();
        refreshReTileRatios();
      });
      grid.appendChild(btn);
    }
    el('re-split-digraphs-row')?.classList.toggle('hidden', reState.languageCodes.length <= 1);
  }

  function updateReDensityLabels() {
    const totalSquares = reState.width * reState.height;
    const { dlRatio, tlRatio, dwRatio, twRatio } = reState.density;
    const dlPct = Math.round(dlRatio * 100);
    const tlPct = Math.round(tlRatio * 100);
    const dwPct = Math.round(dwRatio * 100);
    const twPct = Math.round(twRatio * 100);
    const totalPct = Math.round((dlRatio + tlRatio + dwRatio + twRatio) * 100);
    if (el('re-density-heading')) {
      el('re-density-heading').textContent = `Bonus Square Density (${totalPct}% total)`;
    }
    const items = [
      ['re-density-dl', 're-density-dl-label', 'bonus-DOUBLE_LETTER', '2L', dlPct, dlRatio],
      ['re-density-tl', 're-density-tl-label', 'bonus-TRIPLE_LETTER', '3L', tlPct, tlRatio],
      ['re-density-dw', 're-density-dw-label', 'bonus-DOUBLE_WORD', '2W', dwPct, dwRatio],
      ['re-density-tw', 're-density-tw-label', 'bonus-TRIPLE_WORD', '3W', twPct, twRatio]
    ];
    for (const [sliderId, labelId, swatchCls, tag, pct, ratio] of items) {
      if (el(sliderId)) el(sliderId).value = String(pct);
      const lbl = el(labelId);
      if (lbl) {
        const est = Math.round(totalSquares * ratio);
        lbl.textContent = '';
        const sw = document.createElement('span');
        sw.className = `re-swatch ${swatchCls}`;
        lbl.appendChild(sw);
        const txt = document.createElement('span');
        txt.textContent = ` ${tag}: ${pct}% (${est})`;
        lbl.appendChild(txt);
      }
    }
  }

  function syncReCoordInspector() {
    const cx = Math.max(0, Math.min(reState.width - 1, reState.selectedCoord.x));
    const cy = Math.max(0, Math.min(reState.height - 1, reState.selectedCoord.y));
    reState.selectedCoord = { x: cx, y: cy };
    const colStr = reColumnLabel(cx);
    const bonus = reState.previewBonuses.get(reCoordKey(cx, cy)) || 'NONE';
    const bLabel = RE_BONUS_LABELS[bonus] || 'Erase';
    if (el('re-coord-label')) el('re-coord-label').textContent = `Selected square: ${colStr}${cy + 1} (${bLabel})`;
    if (el('re-coord-col-text')) el('re-coord-col-text').textContent = `Col ${colStr}`;
    if (el('re-coord-row-text')) el('re-coord-row-text').textContent = `Row ${cy + 1}`;
    if (el('btn-re-coord-x-dec')) el('btn-re-coord-x-dec').disabled = cx <= 0;
    if (el('btn-re-coord-x-inc')) el('btn-re-coord-x-inc').disabled = cx >= reState.width - 1;
    if (el('btn-re-coord-y-dec')) el('btn-re-coord-y-dec').disabled = cy <= 0;
    if (el('btn-re-coord-y-inc')) el('btn-re-coord-y-inc').disabled = cy >= reState.height - 1;
  }

  function syncReConditionalControls() {
    const kind = reState.bonusKind;
    const isRandomKind = kind === 'SYMMETRIC_RANDOM' || kind === 'FULLY_RANDOM';
    el('re-geo-pattern-field')?.classList.toggle('hidden', kind !== 'REPEATING_GEOMETRIC');
    el('re-random-controls')?.classList.toggle('hidden', !isRandomKind);
    el('btn-re-customize-manual')?.classList.toggle('hidden', kind === 'CUSTOM');

    const kindLabel = kind === 'CUSTOM' ? 'Custom Painted' : formatBonusKindLabel(kind);
    if (el('re-mode-badge')) el('re-mode-badge').textContent = kindLabel;
    if (el('re-acc-bonus-summary')) el('re-acc-bonus-summary').textContent = kindLabel;

    // Width / Height stepper buttons & sliders (4..100)
    if (el('re-width')) el('re-width').value = String(reState.width);
    if (el('re-width-slider')) el('re-width-slider').value = String(reState.width);
    if (el('re-height')) el('re-height').value = String(reState.height);
    if (el('re-height-slider')) el('re-height-slider').value = String(reState.height);
    if (el('btn-re-width-dec')) el('btn-re-width-dec').disabled = reState.width <= RE_MIN_DIM;
    if (el('btn-re-width-inc')) el('btn-re-width-inc').disabled = reState.width >= RE_MAX_DIM;
    if (el('btn-re-height-dec')) el('btn-re-height-dec').disabled = reState.height <= RE_MIN_DIM;
    if (el('btn-re-height-inc')) el('btn-re-height-inc').disabled = reState.height >= RE_MAX_DIM;

    const topoText = formatTopologyLabel(reState.wrapH, reState.wrapV);
    if (el('re-size-heading')) {
      el('re-size-heading').textContent = `Board Size: ${reState.width}×${reState.height} (${topoText})`;
    }

    // 8-Way symmetry only enabled on square boards (matches Android SymmetrySelectorRow)
    const symSel = el('re-symmetry');
    if (symSel) {
      const isSquare = reState.width === reState.height;
      const opt8 = symSel.querySelector?.('option[value="EIGHT_WAY"]');
      if (opt8) opt8.disabled = !isSquare;
      if (!isSquare && reState.symmetry === 'EIGHT_WAY') {
        reState.symmetry = 'FOUR_WAY';
        symSel.value = 'FOUR_WAY';
      }
    }

    // Reverse reading directions -> opposite-direction bonuses
    const revEnabled = Boolean(el('re-rev-h')?.checked || el('re-rev-v')?.checked);
    el('re-bidir-hint')?.classList.toggle('hidden', revEnabled);
    const bidir = el('re-bidir-double');
    const pal = el('re-palindrome-triple');
    if (bidir) {
      bidir.disabled = !revEnabled;
      if (!revEnabled) bidir.checked = false;
    }
    if (pal) {
      pal.disabled = !revEnabled;
      if (!revEnabled) pal.checked = false;
    }

    // Handicap Blank label (matches Android: shows preserved threshold or default 50)
    const handicapThreshold = reState.handicapBlankDeficit > 0 ? reState.handicapBlankDeficit : 50;
    if (el('re-handicap-blank-label')) {
      el('re-handicap-blank-label').textContent = `Catch-Up Blank Handicap (${handicapThreshold}+ pts behind, No Elo)`;
    }

    // Shifty Board toggle + interval chips + shift types + ring placement
    const shiftyOn = reState.shiftyIntervalTurns > 0;
    if (el('re-shifty-enabled')) el('re-shifty-enabled').checked = shiftyOn;
    el('re-shifty-options')?.classList.toggle('hidden', !shiftyOn);
    document.querySelectorAll('#re-shifty-intervals [data-shifty-interval]').forEach((btn) => {
      const iv = Number(btn.dataset.shiftyInterval);
      const isAct = shiftyOn && reState.shiftyIntervalTurns === iv;
      btn.classList.toggle('active', isAct);
      btn.setAttribute('aria-pressed', isAct ? 'true' : 'false');
    });
    const effLines = reState.shiftyLineShiftsEnabled || !reState.shiftyRingRotationEnabled;
    if (el('re-shifty-lines')) el('re-shifty-lines').checked = effLines;
    if (el('re-shifty-rings')) el('re-shifty-rings').checked = reState.shiftyRingRotationEnabled;
    el('re-shifty-ring-placement')?.classList.toggle('hidden', !reState.shiftyRingRotationEnabled);
    document.querySelectorAll('#re-shifty-ring-placement [data-ring-center]').forEach((btn) => {
      const val = btn.dataset.ringCenter === 'true';
      const isAct = reState.shiftyRingCenterOnly === val;
      btn.classList.toggle('active', isAct);
      btn.setAttribute('aria-pressed', isAct ? 'true' : 'false');
    });

    // Match Clock
    document.querySelectorAll('#re-clock-modes [data-clock-mode]').forEach((btn) => {
      const isAct = btn.dataset.clockMode === reState.clockMode;
      btn.classList.toggle('active', isAct);
      btn.setAttribute('aria-pressed', isAct ? 'true' : 'false');
    });
    el('re-clock-per-turn')?.classList.toggle('hidden', reState.clockMode !== 'PER_TURN');
    el('re-clock-chess')?.classList.toggle('hidden', reState.clockMode !== 'CHESS_CLOCK');
    if (el('re-per-turn-slider')) el('re-per-turn-slider').value = String(reState.perTurnSeconds);
    if (el('re-turn-seconds-label')) el('re-turn-seconds-label').textContent = `Turn Time Limit: ${reState.perTurnSeconds}s`;
    if (el('re-chess-minutes-slider')) el('re-chess-minutes-slider').value = String(reState.chessTotalMinutes);
    if (el('re-chess-minutes-label')) {
      const secs = reState.exactChessSeconds;
      if (secs != null && secs % 60 !== 0) {
        el('re-chess-minutes-label').textContent = `Total Time per Player: ${secs}s`;
      } else {
        const mins = secs != null ? Math.round(secs / 60) : reState.chessTotalMinutes;
        el('re-chess-minutes-label').textContent = `Total Time per Player: ${mins} min`;
      }
    }
    document.querySelectorAll('#re-overtime-policies [data-overtime-policy]').forEach((btn) => {
      const isAct = btn.dataset.overtimePolicy === reState.overtimePolicy;
      btn.classList.toggle('active', isAct);
      btn.setAttribute('aria-pressed', isAct ? 'true' : 'false');
    });

    // Tile Bag & Rack Size
    const autoBag = reState.autoScaleTileBag;
    if (el('re-auto-bag')) el('re-auto-bag').checked = autoBag;
    const effectiveBag = autoBag
      ? (reState.tileRatioInfo?.effectiveBagSize || reState.autoBagSize || 100)
      : reState.manualBagSize;
    if (el('re-auto-bag-label')) {
      el('re-auto-bag-label').textContent = autoBag
        ? `Auto-scale tile bag (${effectiveBag} tiles)`
        : `Manual tile bag (${reState.manualBagSize} tiles)`;
    }
    el('re-manual-bag-controls')?.classList.toggle('hidden', autoBag);
    if (el('re-manual-bag')) {
      el('re-manual-bag').disabled = autoBag;
      el('re-manual-bag').value = String(autoBag ? effectiveBag : reState.manualBagSize);
    }
    if (el('re-manual-bag-slider')) {
      el('re-manual-bag-slider').value = String(Math.max(20, Math.min(RE_MAX_MANUAL_BAG, reState.manualBagSize)));
    }
    if (el('re-rack-size')) el('re-rack-size').value = String(reState.rackSize);
    if (el('re-rack-slider')) el('re-rack-slider').value = String(reState.rackSize);
    if (el('btn-re-rack-dec')) el('btn-re-rack-dec').disabled = reState.rackSize <= 3;
    if (el('btn-re-rack-inc')) el('btn-re-rack-inc').disabled = reState.rackSize >= 12;
    if (el('re-acc-bag-title')) {
      el('re-acc-bag-title').textContent = `Rack: ${reState.rackSize} • Full-Rack Bonus: +${reState.fullRackBonus}`;
    }
    if (el('re-acc-bag-summary')) {
      const baseSummary = autoBag ? `Auto-scale tile bag (${effectiveBag})` : `Manual tile bag (${effectiveBag})`;
      el('re-acc-bag-summary').textContent = reState.customTileDistribution
        ? `${baseSummary} • Custom ratios`
        : baseSummary;
    }

    // Challenge, Honor & Override Lock
    const freePlay = Boolean(el('re-free-play')?.checked);
    reState.freePlayHonorRules = freePlay;
    el('re-challenge-policy-group')?.classList.toggle('hidden', freePlay);
    document.querySelectorAll('#re-challenge-policy-group [data-challenge-policy]').forEach((btn) => {
      btn.classList.toggle('active', btn.dataset.challengePolicy === reState.challengePolicy);
    });
    if (el('re-acc-rules-summary')) {
      el('re-acc-rules-summary').textContent = freePlay
        ? 'Free-Play Honor Rules'
        : (RE_CHALLENGE_LABELS[reState.challengePolicy] || 'Strict Automatic');
    }

    // Word Overrides summary
    const countWords = (raw) => String(raw || '').split(/[,\s;\n\r]+/).filter((t) => t.trim().length >= 2).length;
    const addedCount = countWords(el('re-added-words')?.value);
    const bannedCount = countWords(el('re-banned-words')?.value);
    if (el('re-acc-overrides-summary')) {
      el('re-acc-overrides-summary').textContent = `+${addedCount} / −${bannedCount}`;
    }

    // Top Summary Header Card
    const rawName = (el('re-name')?.value || '').trim();
    const effectiveName = rawName || reState.autoName;
    if (el('re-summary-name')) el('re-summary-name').textContent = effectiveName;
    if (el('re-name-hint')) {
      el('re-name-hint').textContent = rawName
        ? 'Custom name (clear to auto-generate)'
        : 'Auto-generated from settings (edit to customize)';
    }
    const suffixParts = [];
    if (el('re-rev-h')?.checked) suffixParts.push('←');
    if (el('re-rev-v')?.checked) suffixParts.push('↑');
    if (revEnabled && el('re-bidir-double')?.checked) suffixParts.push('↔×2');
    if (revEnabled && el('re-palindrome-triple')?.checked) suffixParts.push('×3');
    if (el('re-steal-blank')?.checked) suffixParts.push('⇄');
    if (el('re-mystery-bonuses')?.checked) suffixParts.push('?');
    if (reState.previewCounts.blocked > 0) suffixParts.push(`${reState.previewCounts.blocked} blocked`);
    if (el('re-board-meta')) {
      const suffix = suffixParts.length ? ` • ${suffixParts.join(' ')}` : '';
      el('re-board-meta').textContent = `${reState.width}×${reState.height} • ${topoText} • ${effectiveBag} tiles${suffix}`;
    }
    if (el('re-summary-sub')) {
      const langsText = reState.languageCodes.map(getLanguageDisplayName).join(', ');
      const clockText = RE_CLOCK_MODE_LABELS[reState.clockMode] || 'No Clock';
      el('re-summary-sub').textContent = `${langsText} • ${clockText}`;
    }

    updateReDensityLabels();
    syncReCoordInspector();
  }

  function buildReLayoutPayload(nameOverride = null) {
    const rawName = nameOverride != null ? nameOverride : (el('re-name')?.value?.trim() || reState.autoName || 'Custom Board');
    return {
      name: rawName,
      width: reState.width,
      height: reState.height,
      wrapH: Boolean(el('re-wrap-h')?.checked),
      wrapV: Boolean(el('re-wrap-v')?.checked),
      language: reState.languageCodes[0] || 'en',
      languageCodes: reState.languageCodes,
      splitDigraphsInMixedLanguage: reState.splitDigraphsInMixedLanguage,
      bonusKind: reState.bonusKind,
      geometricPattern: el('re-geo-pattern')?.value || reState.geometricPattern || 'RINGS',
      seed: Number(el('re-seed')?.value) || reState.seed || 42,
      dlRatio: reState.density.dlRatio,
      tlRatio: reState.density.tlRatio,
      dwRatio: reState.density.dwRatio,
      twRatio: reState.density.twRatio,
      customOverrides: reState.bonusKind === 'CUSTOM' ? serializeOverridesArray(reState.customOverrides) : []
    };
  }

  function paintReSquare(x, y, recordUndo = true, toggleIfMatching = false) {
    if (x < 0 || x >= reState.width || y < 0 || y >= reState.height) return;
    if (recordUndo) pushReUndo();
    promoteToCustomBoardIfNeeded();
    reState.selectedCoord = { x, y };
    const selectedBrush = reState.activeBrush || 'DOUBLE_WORD';
    const currentAtTap = reState.previewBonuses.get(reCoordKey(x, y)) || 'NONE';
    const brush = (toggleIfMatching && currentAtTap === selectedBrush && selectedBrush !== 'NONE')
      ? 'NONE'
      : selectedBrush;
    const targets = reSymmetryCoords(x, y, reState.width, reState.height, reState.symmetry);
    for (const [tx, ty] of targets) {
      const k = reCoordKey(tx, ty);
      const isStart = reState.startZoneSet.has(k);
      if (brush === 'BLOCKED' && isStart) continue;
      if (brush === 'NONE') {
        if (isStart) reState.customOverrides.set(k, 'NONE');
        else reState.customOverrides.delete(k);
      } else {
        reState.customOverrides.set(k, brush);
      }
    }
    refreshRulesetBoardPreview();
  }

  function renderReLargeCanvas(bonuses, startSet) {
    const canvas = el('re-board-canvas');
    if (!canvas || typeof canvas.getContext !== 'function') return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;
    const cw = canvas.width || 420;
    const ch = canvas.height || 420;
    const cellW = cw / reState.width;
    const cellH = ch / reState.height;
    const colors = {
      NONE: '#f3efe6',
      DOUBLE_LETTER: '#93c5fd',
      TRIPLE_LETTER: '#2563eb',
      QUADRUPLE_LETTER: '#1d4ed8',
      DOUBLE_WORD: '#fca5a5',
      TRIPLE_WORD: '#dc2626',
      BLOCKED: '#2d3340'
    };
    ctx.clearRect(0, 0, cw, ch);
    ctx.fillStyle = '#d6cfc2';
    ctx.fillRect(0, 0, cw, ch);
    for (let y = 0; y < reState.height; y++) {
      for (let x = 0; x < reState.width; x++) {
        const k = reCoordKey(x, y);
        const bonus = bonuses.get(k) || 'NONE';
        ctx.fillStyle = colors[bonus] || colors.NONE;
        const pad = Math.min(0.6, cellW * 0.08);
        ctx.fillRect(x * cellW + pad, y * cellH + pad, Math.max(1, cellW - pad * 2), Math.max(1, cellH - pad * 2));
        if (startSet.has(k)) {
          ctx.strokeStyle = '#f59e0b';
          ctx.lineWidth = Math.max(1, Math.min(2, cellW * 0.25));
          ctx.strokeRect(x * cellW + 0.5, y * cellH + 0.5, Math.max(1, cellW - 1), Math.max(1, cellH - 1));
        }
      }
    }
    // Highlight selected coordinate
    const sx = reState.selectedCoord.x;
    const sy = reState.selectedCoord.y;
    ctx.strokeStyle = '#0f766e';
    ctx.lineWidth = 2;
    ctx.strokeRect(sx * cellW, sy * cellH, Math.max(2, cellW), Math.max(2, cellH));
  }

  function refreshRulesetBoardPreview() {
    reState.width = clampReDim(el('re-width')?.value ?? reState.width, 15);
    reState.height = clampReDim(el('re-height')?.value ?? reState.height, 15);
    reState.wrapH = Boolean(el('re-wrap-h')?.checked);
    reState.wrapV = Boolean(el('re-wrap-v')?.checked);
    const rawKind = el('re-bonus-kind')?.value || reState.bonusKind || 'SCALED_CLASSIC';
    reState.bonusKind = rawKind === 'SCALED_STANDARD' ? 'SCALED_CLASSIC' : rawKind;
    reState.geometricPattern = el('re-geo-pattern')?.value || reState.geometricPattern || 'RINGS';
    const parsedSeed = Number(el('re-seed')?.value);
    reState.seed = Number.isFinite(parsedSeed) ? Math.trunc(parsedSeed) : (reState.seed || 42);

    const bonuses = new Map();
    let startSet = computeFallbackStartZone(reState.width, reState.height);
    const langsTag = reState.languageCodes.map((c) => c.toUpperCase()).join('+') || 'EN';
    let autoName = `${reState.width}×${reState.height} ${formatTopologyLabel(reState.wrapH, reState.wrapV)} ${formatBonusKindLabel(reState.bonusKind)} (${langsTag})`;
    let autoBag = (reState.width === 15 && reState.height === 15) ? 100 : computeAndroidAutoScaledBag(reState.width, reState.height);
    let counts = { tw: 0, dw: 0, tl: 0, dl: 0, ql: 0, blocked: 0 };

    if (wasm && typeof wasm.previewBonusLayout === 'function') {
      const res = callJson(wasm.previewBonusLayout, JSON.stringify(buildReLayoutPayload()));
      if (res && res.ok) {
        if (Array.isArray(res.bonuses)) {
          for (const b of res.bonuses) {
            if (b.bonus && b.bonus !== 'NONE') {
              bonuses.set(reCoordKey(b.x, b.y), b.bonus);
            }
          }
        }
        if (Array.isArray(res.startZone) && res.startZone.length) {
          startSet = new Set(res.startZone.map((c) => reCoordKey(c.x, c.y)));
        }
        if (res.autoName) autoName = res.autoName;
        if (res.autoBagSize) autoBag = Number(res.autoBagSize) || autoBag;
        if (res.counts) counts = res.counts;
      }
    } else if (reState.bonusKind === 'CUSTOM') {
      for (const [k, b] of reState.customOverrides.entries()) {
        if (b && b !== 'NONE') bonuses.set(k, b);
      }
      for (const sk of startSet) {
        if (!reState.customOverrides.has(sk)) bonuses.set(sk, 'DOUBLE_WORD');
      }
    } else {
      for (const sk of startSet) bonuses.set(sk, 'DOUBLE_WORD');
    }

    if (!counts.tw && !counts.dw && !counts.tl && !counts.dl && !counts.blocked && bonuses.size > 0) {
      counts = { tw: 0, dw: 0, tl: 0, dl: 0, ql: 0, blocked: 0 };
      for (const b of bonuses.values()) {
        if (b === 'TRIPLE_WORD') counts.tw++;
        else if (b === 'DOUBLE_WORD') counts.dw++;
        else if (b === 'TRIPLE_LETTER') counts.tl++;
        else if (b === 'DOUBLE_LETTER') counts.dl++;
        else if (b === 'QUADRUPLE_LETTER') counts.ql++;
        else if (b === 'BLOCKED') counts.blocked++;
      }
    }

    reState.previewBonuses = bonuses;
    reState.previewCounts = counts;
    reState.startZoneSet = startSet;
    reState.autoName = autoName;
    reState.autoBagSize = autoBag;

    const nameInp = el('re-name');
    if (nameInp) nameInp.placeholder = autoName;

    if (el('re-bonus-counts')) {
      el('re-bonus-counts').textContent = `3W: ${counts.tw} • 2W: ${counts.dw} • 3L: ${counts.tl} • 2L: ${counts.dl} • ■: ${counts.blocked}`;
    }

    syncReConditionalControls();
    syncReUndoButtons();

    const grid = el('re-board-grid');
    const canvas = el('re-board-canvas');
    const useLargeCanvas = reState.width * reState.height > 625;
    if (grid) grid.classList.toggle('hidden', useLargeCanvas);
    if (canvas) canvas.classList.toggle('hidden', !useLargeCanvas);

    if (useLargeCanvas) {
      if (grid) grid.textContent = '';
      renderReLargeCanvas(bonuses, startSet);
      return;
    }

    if (!grid) return;
    grid.textContent = '';
    grid.style?.setProperty?.('--re-cols', String(reState.width));
    grid.style?.setProperty?.('--re-rows', String(reState.height));

    for (let y = 0; y < reState.height; y++) {
      for (let x = 0; x < reState.width; x++) {
        const k = reCoordKey(x, y);
        const bonus = bonuses.get(k) || 'NONE';
        const isStart = startSet.has(k);
        const cell = document.createElement('button');
        cell.type = 'button';
        cell.className = `re-cell${bonus !== 'NONE' ? ` bonus-${bonus}` : ''}${isStart ? ' is-start' : ''}`;
        cell.dataset.rx = String(x);
        cell.dataset.ry = String(y);
        cell.dataset.bonus = bonus;
        cell.textContent = bonus !== 'NONE' ? (RE_BONUS_LABELS[bonus] || '') : (isStart ? '◎' : '');
        cell.setAttribute('aria-label', `Row ${y + 1}, Column ${x + 1}${bonus !== 'NONE' ? `, ${bonus}` : ''}${isStart ? ', Start Zone' : ''}`);
        cell.addEventListener('pointerdown', (ev) => {
          ev.preventDefault?.();
          reState.isPainting = true;
          reState.lastPointerPaintTs = Date.now();
          paintReSquare(x, y, true, false);
        });
        cell.addEventListener('pointerenter', () => {
          if (reState.isPainting) {
            paintReSquare(x, y, false, false);
          }
        });
        cell.addEventListener('click', () => {
          if (Date.now() - reState.lastPointerPaintTs > 250) {
            paintReSquare(x, y, true, false);
          }
        });
        grid.appendChild(cell);
      }
    }
  }

  function refreshReTileRatios({ applyPreset = null, nudgeCategory = null, nudgeDelta = 0 } = {}) {
    if (!wasm || typeof wasm.getTileDistribution !== 'function') return;
    const payload = {
      languageCodes: reState.languageCodes,
      splitDigraphsInMixedLanguage: reState.splitDigraphsInMixedLanguage,
      width: reState.width,
      height: reState.height,
      autoScaleTileBag: reState.autoScaleTileBag,
      targetTileBagSize: reState.manualBagSize
    };
    if (applyPreset) {
      payload.applyPreset = applyPreset;
    } else if (reState.customTileDistribution) {
      payload.customTileDistribution = reState.customTileDistribution;
    }
    if (nudgeCategory && nudgeDelta) {
      payload.nudgeCategory = nudgeCategory;
      payload.nudgeDelta = nudgeDelta;
    }
    const res = callJson(wasm.getTileDistribution, JSON.stringify(payload));
    if (!res || !res.ok) return;
    reState.tileRatioInfo = res;
    if (applyPreset === 'LANGUAGE_DEFAULT') {
      reState.customTileDistribution = null;
      reState.activeRatioPreset = 'LANGUAGE_DEFAULT';
    } else if (applyPreset || nudgeCategory) {
      reState.customTileDistribution = res.specs.map((s) => ({
        symbol: s.symbol,
        count: s.count,
        points: s.points,
        isBlank: s.isBlank
      }));
      if (applyPreset) reState.activeRatioPreset = applyPreset;
    }
    renderReTileRatiosUi();
    syncReConditionalControls();
  }

  function renderReTileRatiosUi() {
    const info = reState.tileRatioInfo;
    const isCustom = reState.customTileDistribution != null;
    if (el('re-custom-ratios-toggle')) el('re-custom-ratios-toggle').checked = isCustom;
    el('re-ratio-nudges')?.classList.toggle('hidden', !isCustom);
    document.querySelectorAll('#re-ratio-presets [data-ratio-preset]').forEach((btn) => {
      const pid = btn.dataset.ratioPreset;
      btn.classList.toggle('active', (!isCustom && pid === 'LANGUAGE_DEFAULT') || (isCustom && pid === reState.activeRatioPreset));
    });
    if (!info) return;

    if (el('re-ratio-seg-vowels')) el('re-ratio-seg-vowels').style.width = `${info.hasVowelConsonantSplit ? info.vowelPercent : 0}%`;
    if (el('re-ratio-seg-cons')) el('re-ratio-seg-cons').style.width = `${info.hasVowelConsonantSplit ? info.consonantPercent : info.otherPercent}%`;
    if (el('re-ratio-seg-blanks')) el('re-ratio-seg-blanks').style.width = `${info.blankPercent}%`;

    if (el('re-ratio-summary')) {
      el('re-ratio-summary').textContent = info.hasVowelConsonantSplit
        ? `Vowels ${info.vowelPercent}% · Consonants ${info.consonantPercent}% · Blanks ${info.blankPercent}%`
        : `Symbols ${info.otherPercent}% · Blanks ${info.blankPercent}%`;
    }
    if (el('re-ratio-avg-pts')) {
      const avgText = `Avg ${Number(info.averagePoints || 0).toFixed(1)} pts/tile`;
      const exclText = info.excludedCount > 0 ? ` • ${info.excludedCount} off` : '';
      const scaleText = (isCustom && info.isScaled) ? ` • ${info.totalTiles} → ${info.effectiveBagSize} scaled` : '';
      el('re-ratio-avg-pts').textContent = `${avgText}${exclText}${scaleText}`;
    }
    const useExactBtn = el('btn-re-ratio-use-exact');
    if (useExactBtn) {
      const showExact = isCustom && info.isScaled && info.totalTiles >= RE_MIN_MANUAL_BAG && info.totalTiles <= RE_MAX_MANUAL_BAG;
      useExactBtn.classList.toggle('hidden', !showExact);
      if (showExact) useExactBtn.textContent = `Use exact count (${info.totalTiles})`;
    }
    if (el('btn-re-toggle-tile-studio')) {
      el('btn-re-toggle-tile-studio').textContent = `Edit Individual Tiles (${info.specs.length})`;
    }

    const drawer = el('re-tile-studio-drawer');
    if (drawer) drawer.classList.toggle('hidden', !reState.tileStudioOpen);
    if (!reState.tileStudioOpen) return;

    const list = el('re-tile-studio-list');
    if (!list) return;
    list.textContent = '';
    const activeNonBlanks = info.specs.filter((s) => !s.isBlank && s.count > 0).length;

    info.specs.forEach((spec, idx) => {
      const row = document.createElement('div');
      row.className = `re-tile-row${spec.count === 0 ? ' excluded' : ''}`;

      const badge = document.createElement('span');
      badge.className = 're-tile-badge';
      badge.textContent = spec.isBlank ? '?' : spec.symbol;

      const meta = document.createElement('div');
      meta.className = 're-tile-meta';
      const title = document.createElement('strong');
      title.textContent = `${spec.isBlank ? 'Blank' : spec.symbol} (${spec.points} pts)`;
      const share = info.totalTiles > 0 ? ((spec.count * 100) / info.totalTiles).toFixed(1) : '0.0';
      const sub = document.createElement('span');
      sub.className = 'muted-label';
      sub.textContent = info.isScaled ? `${share}% → ${spec.scaledCount} in bag` : `${share}%`;
      meta.append(title, sub);

      const controls = document.createElement('div');
      controls.className = 're-mini-stepper';
      const decBtn = document.createElement('button');
      decBtn.type = 'button';
      decBtn.className = 'btn btn-tonal btn-sm';
      decBtn.textContent = '−';
      decBtn.disabled = spec.count <= 0 || (!spec.isBlank && spec.count === 1 && activeNonBlanks <= 1);
      decBtn.addEventListener('click', () => updateReSingleTileSpec(idx, { count: Math.max(0, spec.count - 1) }));

      const countSpan = document.createElement('span');
      countSpan.textContent = String(spec.count);

      const incBtn = document.createElement('button');
      incBtn.type = 'button';
      incBtn.className = 'btn btn-tonal btn-sm';
      incBtn.textContent = '+';
      incBtn.disabled = spec.count >= 999;
      incBtn.addEventListener('click', () => updateReSingleTileSpec(idx, { count: Math.min(999, spec.count + 1) }));

      controls.append(decBtn, countSpan, incBtn);

      if (reState.tileEditPoints && !spec.isBlank) {
        const ptsDec = document.createElement('button');
        ptsDec.type = 'button';
        ptsDec.className = 'btn btn-ghost btn-sm';
        ptsDec.textContent = '−pt';
        ptsDec.disabled = spec.points <= 0;
        ptsDec.addEventListener('click', () => updateReSingleTileSpec(idx, { points: Math.max(0, spec.points - 1) }));

        const ptsInc = document.createElement('button');
        ptsInc.type = 'button';
        ptsInc.className = 'btn btn-ghost btn-sm';
        ptsInc.textContent = '+pt';
        ptsInc.disabled = spec.points >= 100;
        ptsInc.addEventListener('click', () => updateReSingleTileSpec(idx, { points: Math.min(100, spec.points + 1) }));
        controls.append(ptsDec, ptsInc);
      }

      row.append(badge, meta, controls);
      list.appendChild(row);
    });
  }

  function updateReSingleTileSpec(targetIdx, patch) {
    const base = reState.customTileDistribution
      ? reState.customTileDistribution.map((s) => ({ ...s }))
      : (reState.tileRatioInfo?.specs || []).map((s) => ({
          symbol: s.symbol,
          count: s.count,
          points: s.points,
          isBlank: s.isBlank
        }));
    if (!base[targetIdx]) return;
    base[targetIdx] = { ...base[targetIdx], ...patch };
    if (!base.some((s) => !s.isBlank && s.count > 0)) return;
    reState.customTileDistribution = base;
    reState.activeRatioPreset = 'CUSTOM';
    refreshReTileRatios();
  }

  function applyReTransform(kind) {
    pushReUndo();
    promoteToCustomBoardIfNeeded();
    const oldW = reState.width;
    const oldH = reState.height;
    const next = new Map();
    if (kind === 'CLEAR') {
      for (const sk of reState.startZoneSet) next.set(sk, 'DOUBLE_WORD');
      reState.customOverrides = next;
      refreshRulesetBoardPreview();
      return;
    }
    if (kind === 'BORDER' || kind === 'CORNERS' || kind === 'DIAGONALS') {
      for (const [k, v] of reState.customOverrides.entries()) next.set(k, v);
      const brush = reState.activeBrush || 'DOUBLE_WORD';
      const paintCoord = (cx, cy) => {
        const k = reCoordKey(cx, cy);
        const isStart = reState.startZoneSet.has(k);
        if (brush === 'BLOCKED' && isStart) return;
        if (brush === 'NONE') {
          if (isStart) next.set(k, 'NONE');
          else next.delete(k);
        } else {
          next.set(k, brush);
        }
      };
      if (kind === 'BORDER') {
        for (let x = 0; x < oldW; x++) { paintCoord(x, 0); paintCoord(x, oldH - 1); }
        for (let y = 1; y < oldH - 1; y++) { paintCoord(0, y); paintCoord(oldW - 1, y); }
      } else if (kind === 'CORNERS') {
        paintCoord(0, 0);
        paintCoord(oldW - 1, 0);
        paintCoord(0, oldH - 1);
        paintCoord(oldW - 1, oldH - 1);
      } else if (kind === 'DIAGONALS') {
        const steps = Math.max(oldW, oldH);
        for (let i = 0; i < steps; i++) {
          const x1 = oldW <= 1 ? 0 : Math.round((i * (oldW - 1)) / Math.max(1, steps - 1));
          const y1 = oldH <= 1 ? 0 : Math.round((i * (oldH - 1)) / Math.max(1, steps - 1));
          paintCoord(x1, y1);
          paintCoord(oldW - 1 - x1, y1);
        }
      }
      reState.customOverrides = next;
      refreshRulesetBoardPreview();
      return;
    }
    const newW = kind === 'ROTATE_90' ? oldH : oldW;
    const newH = kind === 'ROTATE_90' ? oldW : oldH;
    const newStart = computeFallbackStartZone(newW, newH);
    for (const [k, bonus] of reState.customOverrides.entries()) {
      const [xs, ys] = k.split(',');
      const x = Number(xs);
      const y = Number(ys);
      let nx = x;
      let ny = y;
      if (kind === 'ROTATE_90') {
        nx = oldH - 1 - y;
        ny = x;
      } else if (kind === 'FLIP_H') {
        nx = oldW - 1 - x;
      } else if (kind === 'FLIP_V') {
        ny = oldH - 1 - y;
      }
      if (nx < 0 || nx >= newW || ny < 0 || ny >= newH) continue;
      const nk = reCoordKey(nx, ny);
      if (bonus === 'BLOCKED' && newStart.has(nk)) continue;
      next.set(nk, bonus);
    }
    for (const sk of newStart) {
      if (!next.has(sk)) next.set(sk, 'NONE');
    }
    reState.width = newW;
    reState.height = newH;
    if (el('re-width')) el('re-width').value = String(newW);
    if (el('re-height')) el('re-height').value = String(newH);
    reState.customOverrides = next;
    refreshRulesetBoardPreview();
  }

  function applyReBoardTemplate(templateId) {
    pushReUndo();
    const w = reState.width;
    const h = reState.height;
    const startSet = computeFallbackStartZone(w, h);
    if (templateId === 'EMPTY') {
      const next = new Map();
      for (const sk of startSet) next.set(sk, 'DOUBLE_WORD');
      reState.bonusKind = 'CUSTOM';
      reState.customOverrides = next;
      if (el('re-bonus-kind')) el('re-bonus-kind').value = 'CUSTOM';
      refreshRulesetBoardPreview();
      return;
    }
    let tplKind = 'SCALED_CLASSIC';
    let tplGeo = reState.geometricPattern || 'RINGS';
    let tplSeed = reState.seed || 42;
    if (templateId === 'RINGS' || templateId === 'GRID' || templateId === 'DIAGONALS' || templateId === 'CHECKERBOARD') {
      tplKind = 'REPEATING_GEOMETRIC';
      tplGeo = templateId;
    } else if (templateId === 'SYMMETRIC_RANDOM') {
      tplKind = 'SYMMETRIC_RANDOM';
      tplSeed = Math.floor(Math.random() * 999999) + 1;
    } else if (templateId === 'STANDARD') {
      tplKind = 'SCALED_CLASSIC';
    }
    if (wasm && typeof wasm.previewBonusLayout === 'function') {
      const res = callJson(wasm.previewBonusLayout, JSON.stringify({
        ...buildReLayoutPayload(),
        bonusKind: tplKind,
        geometricPattern: tplGeo,
        seed: tplSeed,
        customOverrides: []
      }));
      if (res?.ok && Array.isArray(res.bonuses)) {
        const next = new Map();
        for (const b of res.bonuses) {
          if (b.bonus && b.bonus !== 'NONE') next.set(reCoordKey(b.x, b.y), b.bonus);
        }
        for (const sk of startSet) {
          if (!next.has(sk)) next.set(sk, 'NONE');
        }
        reState.bonusKind = 'CUSTOM';
        reState.customOverrides = next;
        if (el('re-bonus-kind')) el('re-bonus-kind').value = 'CUSTOM';
        refreshRulesetBoardPreview();
        return;
      }
    }
    reState.bonusKind = tplKind;
    reState.geometricPattern = tplGeo;
    reState.seed = tplSeed;
    reState.customOverrides = new Map();
    if (el('re-bonus-kind')) el('re-bonus-kind').value = tplKind === 'SCALED_CLASSIC' ? 'SCALED_STANDARD' : tplKind;
    refreshRulesetBoardPreview();
  }

  function openReIoDrawer(mode, label, text, showApply) {
    reState.ioMode = mode;
    const drawer = el('re-io-drawer');
    const lbl = el('re-io-label');
    const ta = el('re-io-text');
    const applyBtn = el('btn-re-io-apply');
    const status = el('re-io-status');
    if (lbl) lbl.textContent = label;
    if (ta) ta.value = text;
    if (applyBtn) applyBtn.classList.toggle('hidden', !showApply);
    if (status) status.textContent = '';
    if (drawer) drawer.classList.remove('hidden');
  }

  function populateEditorFieldsFromRuleset(src, { copyAsNew = false, preservePresetName = false } = {}) {
    const r = src || {};
    const w = clampReDim(r.width ?? r.boardWidth ?? 15, 15);
    const h = clampReDim(r.height ?? r.boardHeight ?? 15, 15);
    reState.editingId = (!copyAsNew && r.isCustom && r.id) ? r.id : null;
    reState.width = w;
    reState.height = h;
    reState.wrapH = Boolean(r.wrapH);
    reState.wrapV = Boolean(r.wrapV);
    reState.bonusKind = String(r.bonusKind || 'SCALED_CLASSIC').toUpperCase();
    if (reState.bonusKind === 'SCALED_STANDARD') reState.bonusKind = 'SCALED_CLASSIC';
    reState.geometricPattern = String(r.geometricPattern || 'RINGS').toUpperCase();
    reState.seed = Number.isFinite(Number(r.seed)) ? Math.trunc(Number(r.seed)) : 42;
    reState.density = clampReDensity({
      dlRatio: r.dlRatio != null ? r.dlRatio : RE_DEFAULT_DENSITY.dlRatio,
      tlRatio: r.tlRatio != null ? r.tlRatio : RE_DEFAULT_DENSITY.tlRatio,
      dwRatio: r.dwRatio != null ? r.dwRatio : RE_DEFAULT_DENSITY.dwRatio,
      twRatio: r.twRatio != null ? r.twRatio : RE_DEFAULT_DENSITY.twRatio
    });
    reState.customOverrides = overridesArrayToMap(r.customOverrides);
    reState.selectedCoord = { x: Math.floor(w / 2), y: Math.floor(h / 2) };
    reState.undoStack = [];
    reState.redoStack = [];
    reState.isPainting = false;

    const rawLangs = Array.isArray(r.languageCodes) && r.languageCodes.length
      ? r.languageCodes
      : [r.language || lastMatchConfig.language || 'en'];
    reState.languageCodes = Array.from(new Set(rawLangs.map((c) => String(c || 'en').toLowerCase())));
    reState.splitDigraphsInMixedLanguage = r.splitDigraphsInMixedLanguage !== false;

    reState.clockMode = ['NONE', 'PER_TURN', 'CHESS_CLOCK'].includes(String(r.clockMode || '').toUpperCase())
      ? String(r.clockMode).toUpperCase()
      : 'NONE';
    reState.perTurnSeconds = Math.max(15, Math.min(300, Math.round((Number(r.perTurnSeconds) || 60) / 15) * 15));
    const chessSecs = Number(r.chessTotalSeconds) || 1500;
    reState.exactChessSeconds = chessSecs;
    reState.chessTotalMinutes = Math.max(3, Math.min(60, Math.round(chessSecs / 60)));
    reState.overtimePolicy = String(r.overtimePolicy || 'POINT_PENALTY_PER_MINUTE').toUpperCase() === 'FORFEIT_ON_EXPIRY'
      ? 'FORFEIT_ON_EXPIRY'
      : 'POINT_PENALTY_PER_MINUTE';

    const deficit = Math.max(0, Number(r.handicapBlankDeficit) || 0);
    reState.handicapBlankEnabled = deficit > 0;
    reState.handicapBlankDeficit = deficit;

    const shiftyIv = Number(r.shiftyIntervalTurns) || 0;
    reState.shiftyIntervalTurns = shiftyIv > 0 ? Math.max(2, Math.min(12, shiftyIv)) : 0;
    if (reState.shiftyIntervalTurns > 0) reState.shiftyLastInterval = reState.shiftyIntervalTurns;
    reState.shiftyRingRotationEnabled = Boolean(r.shiftyRingRotationEnabled);
    reState.shiftyLineShiftsEnabled = (r.shiftyLineShiftsEnabled !== false) || !reState.shiftyRingRotationEnabled;
    reState.shiftyRingCenterOnly = Boolean(r.shiftyRingCenterOnly);

    reState.rackSize = Math.max(3, Math.min(12, Number(r.rackSize) || 7));
    reState.fullRackBonus = r.fullRackBonus != null ? Math.max(0, Number(r.fullRackBonus) || 0) : 50;
    reState.minBagSizeForSwap = Math.max(1, Number(r.minBagSizeForSwap) || 7);
    reState.autoScaleTileBag = r.autoScaleTileBag !== false;
    reState.manualBagSize = Math.max(
      RE_MIN_MANUAL_BAG,
      Math.min(RE_MAX_MANUAL_BAG, Number(r.targetTileBagSize) || computeAndroidAutoScaledBag(w, h))
    );
    reState.customTileDistribution = Array.isArray(r.customTileDistribution) && r.customTileDistribution.length
      ? r.customTileDistribution.map((s) => ({
          symbol: String(s.symbol || ''),
          count: Math.max(0, Math.min(999, Number(s.count) || 0)),
          points: s.isBlank ? 0 : Math.max(0, Math.min(100, Number(s.points) || 0)),
          isBlank: Boolean(s.isBlank)
        }))
      : null;
    reState.activeRatioPreset = reState.customTileDistribution ? 'CUSTOM' : 'LANGUAGE_DEFAULT';
    reState.tileStudioOpen = false;

    reState.freePlayHonorRules = Boolean(r.freePlayHonorRules);
    reState.challengePolicy = ['NONE', 'DOUBLE_CHALLENGE', 'FIVE_POINT_PENALTY'].includes(String(r.challengePolicy || '').toUpperCase())
      ? String(r.challengePolicy).toUpperCase()
      : 'NONE';
    reState.overrideLock = Boolean(r.overrideLock);

    const titleEl = el('ruleset-editor-title');
    if (titleEl) {
      titleEl.textContent = reState.editingId ? 'Edit Ruleset' : 'New Ruleset';
    }
    const nameEl = el('re-name');
    if (nameEl) {
      if (reState.editingId || preservePresetName) {
        nameEl.value = r.name || '';
        reState.nameManuallyEdited = Boolean(nameEl.value.trim());
      } else if (copyAsNew && r.name && r.id !== 'STANDARD') {
        nameEl.value = `${r.name} (Custom)`;
        reState.nameManuallyEdited = true;
      } else {
        nameEl.value = '';
        reState.nameManuallyEdited = false;
      }
    }

    if (el('re-width')) el('re-width').value = String(w);
    if (el('re-width-slider')) el('re-width-slider').value = String(w);
    if (el('re-height')) el('re-height').value = String(h);
    if (el('re-height-slider')) el('re-height-slider').value = String(h);
    if (el('re-wrap-h')) el('re-wrap-h').checked = reState.wrapH;
    if (el('re-wrap-v')) el('re-wrap-v').checked = reState.wrapV;
    if (el('re-bonus-kind')) {
      el('re-bonus-kind').value = reState.bonusKind === 'SCALED_CLASSIC' ? 'SCALED_STANDARD' : reState.bonusKind;
    }
    if (el('re-geo-pattern')) el('re-geo-pattern').value = reState.geometricPattern;
    if (el('re-seed')) el('re-seed').value = String(reState.seed);

    if (el('re-rev-h')) el('re-rev-h').checked = Boolean(r.allowReverseH);
    if (el('re-rev-v')) el('re-rev-v').checked = Boolean(r.allowReverseV);
    if (el('re-bidir-double')) el('re-bidir-double').checked = Boolean(r.doubleBidirectionalWords);
    if (el('re-palindrome-triple')) el('re-palindrome-triple').checked = Boolean(r.triplePalindromeWords);
    if (el('re-steal-blank')) el('re-steal-blank').checked = Boolean(r.allowStealBlank);
    if (el('re-mystery-bonuses')) el('re-mystery-bonuses').checked = Boolean(r.mysteryBonusSquares);
    if (el('re-handicap-blank-enabled')) el('re-handicap-blank-enabled').checked = reState.handicapBlankEnabled;
    if (el('re-split-digraphs')) el('re-split-digraphs').checked = reState.splitDigraphsInMixedLanguage;
    if (el('re-free-play')) el('re-free-play').checked = reState.freePlayHonorRules;
    if (el('re-override-lock')) el('re-override-lock').checked = reState.overrideLock;
    if (el('re-added-words')) el('re-added-words').value = String(r.addedWords || '');
    if (el('re-banned-words')) el('re-banned-words').value = String(r.bannedWords || '');

    el('re-io-drawer')?.classList.add('hidden');
    setReError('');
    renderRePresetsStrip();
    renderReLanguagesGrid();
    refreshRulesetBoardPreview();
    refreshReTileRatios();
  }

  function openRulesetEditor(sourceRuleset, { copyAsNew = false } = {}) {
    populateEditorFieldsFromRuleset(sourceRuleset || findRulesetById('STANDARD'), { copyAsNew });
    openModal('modal-ruleset-editor');
  }

  function collectRulesetObjectFromEditor() {
    const width = clampReDim(el('re-width')?.value ?? reState.width, 15);
    const height = clampReDim(el('re-height')?.value ?? reState.height, 15);
    const allowReverseH = Boolean(el('re-rev-h')?.checked);
    const allowReverseV = Boolean(el('re-rev-v')?.checked);
    const hasRev = allowReverseH || allowReverseV;
    const autoScaleTileBag = reState.autoScaleTileBag;
    const shiftyIntervalTurns = reState.shiftyIntervalTurns > 0
      ? Math.max(2, Math.min(12, reState.shiftyIntervalTurns))
      : 0;
    const rawName = (el('re-name')?.value || '').replace(/[\r\n]/g, ' ').trim();
    const name = rawName || reState.autoName || `${width}×${height} Custom`;
    const id = reState.editingId || `custom-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`;
    const freePlayHonorRules = Boolean(el('re-free-play')?.checked);
    const handicapBlankDeficit = reState.handicapBlankEnabled
      ? (reState.handicapBlankDeficit > 0 ? reState.handicapBlankDeficit : 50)
      : 0;
    const chessTotalSeconds = reState.exactChessSeconds != null
      ? reState.exactChessSeconds
      : (Math.max(3, Math.min(60, reState.chessTotalMinutes)) * 60);
    const activeTileDist = reState.customTileDistribution
      ? reState.customTileDistribution.filter((s) => s.count > 0)
      : null;

    return {
      id,
      name,
      isCustom: true,
      width,
      height,
      wrapH: Boolean(el('re-wrap-h')?.checked),
      wrapV: Boolean(el('re-wrap-v')?.checked),
      bonusKind: reState.bonusKind,
      geometricPattern: el('re-geo-pattern')?.value || 'RINGS',
      seed: Number.isFinite(Number(el('re-seed')?.value)) ? Math.trunc(Number(el('re-seed')?.value)) : 42,
      dlRatio: reState.density.dlRatio,
      tlRatio: reState.density.tlRatio,
      dwRatio: reState.density.dwRatio,
      twRatio: reState.density.twRatio,
      customOverrides: reState.bonusKind === 'CUSTOM' ? serializeOverridesArray(reState.customOverrides) : [],
      language: reState.languageCodes[0] || 'en',
      languageCodes: [...reState.languageCodes],
      splitDigraphsInMixedLanguage: reState.splitDigraphsInMixedLanguage,
      rackSize: Math.max(3, Math.min(12, Number(el('re-rack-size')?.value) || reState.rackSize || 7)),
      fullRackBonus: Number.isFinite(Number(reState.fullRackBonus)) && reState.fullRackBonus !== '' && reState.fullRackBonus !== null
        ? Math.max(0, Math.trunc(Number(reState.fullRackBonus)))
        : 50,
      minBagSizeForSwap: Math.max(1, Number(reState.minBagSizeForSwap) || 7),
      autoScaleTileBag,
      targetTileBagSize: autoScaleTileBag
        ? null
        : Math.max(RE_MIN_MANUAL_BAG, Math.min(RE_MAX_MANUAL_BAG, Number(el('re-manual-bag')?.value) || reState.manualBagSize || 100)),
      customTileDistribution: activeTileDist && activeTileDist.some((s) => !s.isBlank) ? activeTileDist : null,
      clockMode: reState.clockMode,
      perTurnSeconds: Math.max(15, Math.min(300, reState.perTurnSeconds)),
      chessTotalSeconds,
      overtimePolicy: reState.overtimePolicy,
      allowReverseH,
      allowReverseV,
      doubleBidirectionalWords: hasRev && Boolean(el('re-bidir-double')?.checked),
      triplePalindromeWords: hasRev && Boolean(el('re-palindrome-triple')?.checked),
      allowStealBlank: Boolean(el('re-steal-blank')?.checked),
      mysteryBonusSquares: Boolean(el('re-mystery-bonuses')?.checked),
      freePlayHonorRules,
      challengePolicy: freePlayHonorRules ? 'NONE' : reState.challengePolicy,
      overrideLock: Boolean(el('re-override-lock')?.checked),
      handicapBlankDeficit,
      shiftyIntervalTurns,
      shiftyLineShiftsEnabled: shiftyIntervalTurns > 0 ? (reState.shiftyLineShiftsEnabled || !reState.shiftyRingRotationEnabled) : true,
      shiftyRingRotationEnabled: shiftyIntervalTurns > 0 ? reState.shiftyRingRotationEnabled : false,
      shiftyRingCenterOnly: shiftyIntervalTurns > 0 ? (reState.shiftyRingRotationEnabled && reState.shiftyRingCenterOnly) : false,
      addedWords: (el('re-added-words')?.value || '').trim(),
      bannedWords: (el('re-banned-words')?.value || '').trim()
    };
  }

  function saveRulesetFromEditor({ playImmediately = false } = {}) {
    setReError('');
    const w = Number(el('re-width')?.value);
    const h = Number(el('re-height')?.value);
    if (!Number.isFinite(w) || w < RE_MIN_DIM || w > RE_MAX_DIM || !Number.isFinite(h) || h < RE_MIN_DIM || h > RE_MAX_DIM) {
      setReError(`Board width and height must be between ${RE_MIN_DIM} and ${RE_MAX_DIM}.`);
      return null;
    }
    const saved = collectRulesetObjectFromEditor();
    const existingIdx = customRulesets.findIndex((c) => c.id === saved.id);
    if (existingIdx >= 0) {
      customRulesets[existingIdx] = saved;
    } else {
      customRulesets.unshift(saved);
    }
    saveCustomRulesets();
    lastMatchConfig.preset = saved.id;
    if (saved.language) lastMatchConfig.language = saved.language;
    syncPresetSelectors();
    if (el('cfg-preset')) el('cfg-preset').value = saved.id;
    if (el('mp-host-preset')) el('mp-host-preset').value = saved.id;
    renderHomeScreen();
    closeModal('modal-ruleset-editor');

    if (playImmediately) {
      closeModal('modal-new-match');
      closeModal('modal-new-game');
      closeModal('modal-multiplayer');
      startModeSession({
        ...lastMatchConfig,
        language: saved.language || lastMatchConfig.language || 'en',
        gameMode: 'STANDARD',
        mode: 'SOLO_AI',
        playerCount: 2,
        preset: saved.id,
        customRuleset: JSON.stringify(saved)
      });
    }
    return saved;
  }

  function bindRulesetEditorEvents() {
    window.addEventListener('pointerup', () => {
      reState.isPainting = false;
    });

    // Large-board Canvas painting (>25x25 up to 100x100)
    const canvas = el('re-board-canvas');
    if (canvas) {
      const coordFromEvent = (ev) => {
        const rect = canvas.getBoundingClientRect?.();
        if (!rect || !rect.width || !rect.height) return null;
        const x = Math.floor(((ev.clientX - rect.left) / rect.width) * reState.width);
        const y = Math.floor(((ev.clientY - rect.top) / rect.height) * reState.height);
        return {
          x: Math.max(0, Math.min(reState.width - 1, x)),
          y: Math.max(0, Math.min(reState.height - 1, y))
        };
      };
      canvas.addEventListener('pointerdown', (ev) => {
        const c = coordFromEvent(ev);
        if (!c) return;
        reState.isPainting = true;
        paintReSquare(c.x, c.y, true, false);
      });
      canvas.addEventListener('pointermove', (ev) => {
        if (!reState.isPainting) return;
        const c = coordFromEvent(ev);
        if (c && (c.x !== reState.selectedCoord.x || c.y !== reState.selectedCoord.y)) {
          paintReSquare(c.x, c.y, false, false);
        }
      });
    }

    // Width / Height steppers & sliders (4..100)
    const setReWidth = (nextW) => {
      reState.width = clampReDim(nextW, reState.width);
      if (el('re-width')) el('re-width').value = String(reState.width);
      if (el('re-width-slider')) el('re-width-slider').value = String(reState.width);
      refreshRulesetBoardPreview();
      refreshReTileRatios();
    };
    const setReHeight = (nextH) => {
      reState.height = clampReDim(nextH, reState.height);
      if (el('re-height')) el('re-height').value = String(reState.height);
      if (el('re-height-slider')) el('re-height-slider').value = String(reState.height);
      refreshRulesetBoardPreview();
      refreshReTileRatios();
    };
    el('btn-re-width-dec')?.addEventListener('click', () => setReWidth(reState.width - 1));
    el('btn-re-width-inc')?.addEventListener('click', () => setReWidth(reState.width + 1));
    el('re-width')?.addEventListener('change', (ev) => setReWidth(ev.target.value));
    el('re-width-slider')?.addEventListener('input', (ev) => setReWidth(ev.target.value));
    el('btn-re-height-dec')?.addEventListener('click', () => setReHeight(reState.height - 1));
    el('btn-re-height-inc')?.addEventListener('click', () => setReHeight(reState.height + 1));
    el('re-height')?.addEventListener('change', (ev) => setReHeight(ev.target.value));
    el('re-height-slider')?.addEventListener('input', (ev) => setReHeight(ev.target.value));

    // Name input live update
    el('re-name')?.addEventListener('input', () => {
      reState.nameManuallyEdited = Boolean((el('re-name')?.value || '').trim());
      syncReConditionalControls();
    });

    // Brushes & Symmetry
    document.querySelectorAll('#re-paint-toolbar [data-brush]').forEach((btn) => {
      btn.addEventListener('click', () => {
        reState.activeBrush = btn.dataset.brush || 'DOUBLE_WORD';
        document.querySelectorAll('#re-paint-toolbar [data-brush]').forEach((b) => {
          const isAct = b === btn;
          b.classList.toggle('active', isAct);
          b.setAttribute('aria-pressed', isAct ? 'true' : 'false');
        });
      });
    });

    el('re-symmetry')?.addEventListener('change', (ev) => {
      reState.symmetry = String(ev.target.value || 'FOUR_WAY');
    });

    el('btn-re-customize-manual')?.addEventListener('click', () => {
      pushReUndo();
      snapshotPreviewToCustomOverrides();
      refreshRulesetBoardPreview();
    });

    el('re-bonus-kind')?.addEventListener('change', (ev) => {
      const rawNext = String(ev.target.value || 'SCALED_STANDARD');
      const nextKind = rawNext === 'SCALED_STANDARD' ? 'SCALED_CLASSIC' : rawNext;
      if (nextKind === 'CUSTOM' && reState.bonusKind !== 'CUSTOM') {
        pushReUndo();
        snapshotPreviewToCustomOverrides();
      } else {
        reState.bonusKind = nextKind;
      }
      refreshRulesetBoardPreview();
    });

    ['re-geo-pattern', 're-seed', 're-wrap-h', 're-wrap-v'].forEach((id) => {
      el(id)?.addEventListener('change', () => refreshRulesetBoardPreview());
    });

    // Random Density Sliders & Reset (exact Android BonusDensityConfig caps)
    const bindDensitySlider = (sliderId, key) => {
      const onSlide = (ev) => {
        const pct = Number(ev.target.value) || 0;
        reState.density = clampReDensity({ ...reState.density, [key]: pct / 100 });
        refreshRulesetBoardPreview();
      };
      el(sliderId)?.addEventListener('input', onSlide);
      el(sliderId)?.addEventListener('change', onSlide);
    };
    bindDensitySlider('re-density-dl', 'dlRatio');
    bindDensitySlider('re-density-tl', 'tlRatio');
    bindDensitySlider('re-density-dw', 'dwRatio');
    bindDensitySlider('re-density-tw', 'twRatio');
    el('btn-re-density-reset')?.addEventListener('click', () => {
      reState.density = { ...RE_DEFAULT_DENSITY };
      refreshRulesetBoardPreview();
    });

    el('btn-re-reroll-seed')?.addEventListener('click', () => {
      const nextSeed = Math.floor(Math.random() * 999999) + 1;
      reState.seed = nextSeed;
      if (el('re-seed')) el('re-seed').value = String(nextSeed);
      refreshRulesetBoardPreview();
    });

    // Word directions & House rules
    ['re-rev-h', 're-rev-v', 're-bidir-double', 're-palindrome-triple', 're-steal-blank', 're-mystery-bonuses'].forEach((id) => {
      el(id)?.addEventListener('change', () => syncReConditionalControls());
    });

    el('re-handicap-blank-enabled')?.addEventListener('change', (ev) => {
      reState.handicapBlankEnabled = Boolean(ev.target.checked);
      if (reState.handicapBlankEnabled && reState.handicapBlankDeficit <= 0) {
        reState.handicapBlankDeficit = 50;
      }
      syncReConditionalControls();
    });

    // Shifty Board toggle + interval chips + Shift Types (matches Android ShiftySettingsControls)
    el('re-shifty-enabled')?.addEventListener('change', (ev) => {
      reState.shiftyIntervalTurns = ev.target.checked ? (reState.shiftyLastInterval || 3) : 0;
      syncReConditionalControls();
    });
    document.querySelectorAll('#re-shifty-intervals [data-shifty-interval]').forEach((btn) => {
      btn.addEventListener('click', () => {
        const iv = Number(btn.dataset.shiftyInterval) || 3;
        reState.shiftyIntervalTurns = iv;
        reState.shiftyLastInterval = iv;
        syncReConditionalControls();
      });
    });
    el('re-shifty-lines')?.addEventListener('change', (ev) => {
      const nextLines = Boolean(ev.target.checked);
      reState.shiftyLineShiftsEnabled = nextLines;
      if (!nextLines && !reState.shiftyRingRotationEnabled) {
        reState.shiftyRingRotationEnabled = true;
      }
      syncReConditionalControls();
    });
    el('re-shifty-rings')?.addEventListener('change', (ev) => {
      const nextRings = Boolean(ev.target.checked);
      reState.shiftyRingRotationEnabled = nextRings;
      if (!nextRings && !reState.shiftyLineShiftsEnabled) {
        reState.shiftyLineShiftsEnabled = true;
      }
      syncReConditionalControls();
    });
    document.querySelectorAll('#re-shifty-ring-placement [data-ring-center]').forEach((btn) => {
      btn.addEventListener('click', () => {
        reState.shiftyRingCenterOnly = btn.dataset.ringCenter === 'true';
        syncReConditionalControls();
      });
    });

    // Split digraphs toggle
    el('re-split-digraphs')?.addEventListener('change', (ev) => {
      reState.splitDigraphsInMixedLanguage = Boolean(ev.target.checked);
      refreshReTileRatios();
    });

    // Match Clock controls (exact Android ranges: 15..300 step 15, 3..60 min)
    document.querySelectorAll('#re-clock-modes [data-clock-mode]').forEach((btn) => {
      btn.addEventListener('click', () => {
        reState.clockMode = btn.dataset.clockMode || 'NONE';
        syncReConditionalControls();
      });
    });
    const onPerTurnChange = (ev) => {
      const raw = Number(ev.target.value) || 60;
      reState.perTurnSeconds = Math.max(15, Math.min(300, Math.round(raw / 15) * 15));
      syncReConditionalControls();
    };
    el('re-per-turn-slider')?.addEventListener('input', onPerTurnChange);
    el('re-per-turn-slider')?.addEventListener('change', onPerTurnChange);

    const onChessMinChange = (ev) => {
      const mins = Math.max(3, Math.min(60, Math.round(Number(ev.target.value) || 25)));
      reState.chessTotalMinutes = mins;
      reState.exactChessSeconds = null;
      syncReConditionalControls();
    };
    el('re-chess-minutes-slider')?.addEventListener('input', onChessMinChange);
    el('re-chess-minutes-slider')?.addEventListener('change', onChessMinChange);

    document.querySelectorAll('#re-overtime-policies [data-overtime-policy]').forEach((btn) => {
      btn.addEventListener('click', () => {
        reState.overtimePolicy = btn.dataset.overtimePolicy || 'POINT_PENALTY_PER_MINUTE';
        syncReConditionalControls();
      });
    });

    // Tile Bag (auto-scale + manual 12..10,000) & Rack Size (3..12)
    el('re-auto-bag')?.addEventListener('change', (ev) => {
      reState.autoScaleTileBag = Boolean(ev.target.checked);
      refreshReTileRatios();
      syncReConditionalControls();
    });
    const setManualBag = (raw) => {
      const v = Math.max(RE_MIN_MANUAL_BAG, Math.min(RE_MAX_MANUAL_BAG, Math.round(Number(raw) || 100)));
      reState.manualBagSize = v;
      reState.autoScaleTileBag = false;
      refreshReTileRatios();
      syncReConditionalControls();
    };
    el('re-manual-bag')?.addEventListener('change', (ev) => setManualBag(ev.target.value));
    el('re-manual-bag-slider')?.addEventListener('input', (ev) => setManualBag(ev.target.value));

    const setRackSize = (raw) => {
      reState.rackSize = Math.max(3, Math.min(12, Math.round(Number(raw) || 7)));
      syncReConditionalControls();
    };
    el('btn-re-rack-dec')?.addEventListener('click', () => setRackSize(reState.rackSize - 1));
    el('btn-re-rack-inc')?.addEventListener('click', () => setRackSize(reState.rackSize + 1));
    el('re-rack-size')?.addEventListener('change', (ev) => setRackSize(ev.target.value));
    el('re-rack-slider')?.addEventListener('input', (ev) => setRackSize(ev.target.value));

    // Tile Ratios Controls
    el('re-custom-ratios-toggle')?.addEventListener('change', (ev) => {
      if (ev.target.checked) {
        if (!reState.customTileDistribution && reState.tileRatioInfo?.specs) {
          reState.customTileDistribution = reState.tileRatioInfo.specs.map((s) => ({
            symbol: s.symbol, count: s.count, points: s.points, isBlank: s.isBlank
          }));
          reState.activeRatioPreset = 'CUSTOM';
        }
      } else {
        reState.customTileDistribution = null;
        reState.activeRatioPreset = 'LANGUAGE_DEFAULT';
      }
      refreshReTileRatios();
    });
    document.querySelectorAll('#re-ratio-presets [data-ratio-preset]').forEach((btn) => {
      btn.addEventListener('click', () => {
        refreshReTileRatios({ applyPreset: btn.dataset.ratioPreset });
      });
    });
    document.querySelectorAll('#re-ratio-nudges [data-ratio-nudge]').forEach((btn) => {
      btn.addEventListener('click', () => {
        const [cat, deltaStr] = String(btn.dataset.ratioNudge || '').split(':');
        refreshReTileRatios({ nudgeCategory: cat, nudgeDelta: Number(deltaStr) || 0 });
      });
    });
    el('btn-re-ratio-use-exact')?.addEventListener('click', () => {
      const total = reState.tileRatioInfo?.totalTiles;
      if (total && total >= RE_MIN_MANUAL_BAG && total <= RE_MAX_MANUAL_BAG) {
        setManualBag(total);
      }
    });
    el('btn-re-toggle-tile-studio')?.addEventListener('click', () => {
      if (!reState.customTileDistribution && reState.tileRatioInfo?.specs) {
        reState.customTileDistribution = reState.tileRatioInfo.specs.map((s) => ({
          symbol: s.symbol, count: s.count, points: s.points, isBlank: s.isBlank
        }));
        reState.activeRatioPreset = 'CUSTOM';
      }
      reState.tileStudioOpen = !reState.tileStudioOpen;
      renderReTileRatiosUi();
    });
    el('re-tile-edit-points')?.addEventListener('change', (ev) => {
      reState.tileEditPoints = Boolean(ev.target.checked);
      renderReTileRatiosUi();
    });
    el('btn-re-tile-studio-reset')?.addEventListener('click', () => {
      refreshReTileRatios({ applyPreset: 'LANGUAGE_DEFAULT' });
    });

    // Challenge Policy, Free-Play Honor Rules, Override Lock & Word Overrides
    el('re-free-play')?.addEventListener('change', () => syncReConditionalControls());
    el('re-override-lock')?.addEventListener('change', (ev) => {
      reState.overrideLock = Boolean(ev.target.checked);
      syncReConditionalControls();
    });
    document.querySelectorAll('#re-challenge-policy-group [data-challenge-policy]').forEach((btn) => {
      btn.addEventListener('click', () => {
        reState.challengePolicy = btn.dataset.challengePolicy || 'NONE';
        syncReConditionalControls();
      });
    });
    ['re-added-words', 're-banned-words'].forEach((id) => {
      el(id)?.addEventListener('input', () => syncReConditionalControls());
    });

    // Undo / Redo / Pattern Transforms & Templates
    el('btn-re-undo')?.addEventListener('click', () => {
      if (!reState.undoStack.length) return;
      reState.redoStack.push({
        width: reState.width,
        height: reState.height,
        bonusKind: reState.bonusKind,
        overrides: new Map(reState.customOverrides)
      });
      const prev = reState.undoStack.pop();
      reState.width = prev.width;
      reState.height = prev.height;
      reState.bonusKind = prev.bonusKind;
      reState.customOverrides = new Map(prev.overrides);
      if (el('re-width')) el('re-width').value = String(prev.width);
      if (el('re-height')) el('re-height').value = String(prev.height);
      if (el('re-bonus-kind')) el('re-bonus-kind').value = prev.bonusKind === 'SCALED_CLASSIC' ? 'SCALED_STANDARD' : prev.bonusKind;
      refreshRulesetBoardPreview();
    });

    el('btn-re-redo')?.addEventListener('click', () => {
      if (!reState.redoStack.length) return;
      reState.undoStack.push({
        width: reState.width,
        height: reState.height,
        bonusKind: reState.bonusKind,
        overrides: new Map(reState.customOverrides)
      });
      const next = reState.redoStack.pop();
      reState.width = next.width;
      reState.height = next.height;
      reState.bonusKind = next.bonusKind;
      reState.customOverrides = new Map(next.overrides);
      if (el('re-width')) el('re-width').value = String(next.width);
      if (el('re-height')) el('re-height').value = String(next.height);
      if (el('re-bonus-kind')) el('re-bonus-kind').value = next.bonusKind === 'SCALED_CLASSIC' ? 'SCALED_STANDARD' : next.bonusKind;
      refreshRulesetBoardPreview();
    });

    el('btn-re-rotate')?.addEventListener('click', () => applyReTransform('ROTATE_90'));
    el('btn-re-flip-h')?.addEventListener('click', () => applyReTransform('FLIP_H'));
    el('btn-re-flip-v')?.addEventListener('click', () => applyReTransform('FLIP_V'));
    el('btn-re-border')?.addEventListener('click', () => applyReTransform('BORDER'));
    el('btn-re-corners')?.addEventListener('click', () => applyReTransform('CORNERS'));
    el('btn-re-diagonals')?.addEventListener('click', () => applyReTransform('DIAGONALS'));
    el('btn-re-clear-board')?.addEventListener('click', () => applyReTransform('CLEAR'));

    document.querySelectorAll('[data-board-template]').forEach((btn) => {
      btn.addEventListener('click', () => applyReBoardTemplate(btn.dataset.boardTemplate));
    });

    // Direct Coordinate Inspector & Precision Setter
    el('btn-re-coord-x-dec')?.addEventListener('click', () => {
      reState.selectedCoord.x = Math.max(0, reState.selectedCoord.x - 1);
      syncReCoordInspector();
      if (reState.width * reState.height > 625) renderReLargeCanvas(reState.previewBonuses, reState.startZoneSet);
    });
    el('btn-re-coord-x-inc')?.addEventListener('click', () => {
      reState.selectedCoord.x = Math.min(reState.width - 1, reState.selectedCoord.x + 1);
      syncReCoordInspector();
      if (reState.width * reState.height > 625) renderReLargeCanvas(reState.previewBonuses, reState.startZoneSet);
    });
    el('btn-re-coord-y-dec')?.addEventListener('click', () => {
      reState.selectedCoord.y = Math.max(0, reState.selectedCoord.y - 1);
      syncReCoordInspector();
      if (reState.width * reState.height > 625) renderReLargeCanvas(reState.previewBonuses, reState.startZoneSet);
    });
    el('btn-re-coord-y-inc')?.addEventListener('click', () => {
      reState.selectedCoord.y = Math.min(reState.height - 1, reState.selectedCoord.y + 1);
      syncReCoordInspector();
      if (reState.width * reState.height > 625) renderReLargeCanvas(reState.previewBonuses, reState.startZoneSet);
    });
    el('btn-re-coord-apply')?.addEventListener('click', () => {
      paintReSquare(reState.selectedCoord.x, reState.selectedCoord.y, true, false);
    });

    // Pattern & Ruleset Import / Export
    el('btn-re-export-ascii')?.addEventListener('click', () => {
      if (wasm && typeof wasm.exportBoardPatternAscii === 'function') {
        const res = callJson(wasm.exportBoardPatternAscii, JSON.stringify(buildReLayoutPayload()));
        if (res?.ok) {
          openReIoDrawer('EXPORT_ASCII', `Board ASCII (${res.width}×${res.height}) — Android compatible`, res.ascii, false);
          return;
        }
      }
      const lines = [`# ${el('re-name')?.value?.trim() || reState.autoName} (${reState.width}x${reState.height})`];
      for (let y = 0; y < reState.height; y++) {
        const cols = [];
        for (let x = 0; x < reState.width; x++) {
          const k = reCoordKey(x, y);
          const b = reState.previewBonuses.get(k) || 'NONE';
          const tok = b === 'BLOCKED' ? 'X' : (b === 'NONE' ? (reState.startZoneSet.has(k) ? '◎' : '.') : (RE_BONUS_LABELS[b] || '.'));
          cols.push(tok.padStart(2, ' '));
        }
        lines.push(cols.join(' '));
      }
      openReIoDrawer('EXPORT_ASCII', `Board ASCII (${reState.width}×${reState.height})`, lines.join('\n'), false);
    });

    el('btn-re-toggle-import')?.addEventListener('click', () => {
      openReIoDrawer('IMPORT_BOARD', 'Paste ASCII Board Grid (., 2L, 3L, 4L, 2W, 3W, X, ◎) or Board JSON', '', true);
    });

    el('btn-re-export-json')?.addEventListener('click', () => {
      const obj = collectRulesetObjectFromEditor();
      openReIoDrawer('EXPORT_JSON', 'Ruleset JSON (Portable Export)', JSON.stringify(obj, null, 2), false);
    });

    el('btn-re-import-json')?.addEventListener('click', () => {
      openReIoDrawer('IMPORT_JSON', 'Paste Ruleset JSON to Import', '', true);
    });

    el('btn-re-io-copy')?.addEventListener('click', () => {
      const text = el('re-io-text')?.value || '';
      if (text) copyText(text, 'board pattern');
    });

    el('btn-re-io-close')?.addEventListener('click', () => {
      el('re-io-drawer')?.classList.add('hidden');
    });

    el('btn-re-io-apply')?.addEventListener('click', () => {
      const raw = (el('re-io-text')?.value || '').trim();
      const status = el('re-io-status');
      if (!raw) {
        if (status) status.textContent = 'Paste a board grid or JSON first.';
        return;
      }
      if (reState.ioMode === 'IMPORT_JSON') {
        try {
          const parsed = JSON.parse(raw);
          if (!parsed || typeof parsed !== 'object') throw new Error('Expected a JSON object');
          populateEditorFieldsFromRuleset({ ...parsed, isCustom: false }, { copyAsNew: true, preservePresetName: Boolean(parsed.name) });
          if (status) status.textContent = '✓ Imported ruleset JSON.';
        } catch (err) {
          if (status) status.textContent = `Import failed: ${err?.message || 'Invalid JSON'}`;
        }
        return;
      }
      if (wasm && typeof wasm.parseBoardPattern === 'function') {
        const res = callJson(wasm.parseBoardPattern, raw);
        if (!res?.ok) {
          if (status) status.textContent = res?.error || 'Could not parse board pattern.';
          return;
        }
        pushReUndo();
        reState.width = res.width;
        reState.height = res.height;
        reState.bonusKind = 'CUSTOM';
        reState.customOverrides = overridesArrayToMap(res.overrides);
        if (el('re-width')) el('re-width').value = String(res.width);
        if (el('re-height')) el('re-height').value = String(res.height);
        if (el('re-bonus-kind')) el('re-bonus-kind').value = 'CUSTOM';
        if (res.name && el('re-name') && !el('re-name').value.trim()) {
          el('re-name').value = res.name;
        }
        refreshRulesetBoardPreview();
        if (status) status.textContent = `✓ Imported ${res.width}×${res.height} custom board.`;
      } else {
        if (status) status.textContent = 'Board parser unavailable until engine initializes.';
      }
    });

    el('ruleset-editor-form')?.addEventListener('submit', (ev) => {
      ev.preventDefault();
      saveRulesetFromEditor({ playImmediately: false });
    });

    el('btn-re-save-play')?.addEventListener('click', () => {
      saveRulesetFromEditor({ playImmediately: true });
    });
  }

  function bindUiEvents() {
    bindBoardZoom();
    // Home NavigationRail + Bottom NavigationBar
    document.querySelectorAll('[data-home-tab]').forEach((btn) => {
      btn.addEventListener('click', () => setActiveHomeTab(btn.dataset.homeTab));
    });

    // Home TopAppBar action (single Display & Accessibility entry)
    el('btn-home-display')?.addEventListener('click', () => {
      syncDisplayModalUi();
      openModal('modal-display');
    });

    // Home Resume Card (in-memory live match OR persisted reload recovery)
    const restoreSavedActiveMatch = async (saved) => {
      if (!saved || !saved.config) return false;
      if (!confirmLeavingRoom()) return false;
      try {
        setActiveScreen('match');
        showBoardLoading('Restoring saved game…');
        const cfg = savedMatchConfig(saved);
        const restoredState = await replaySavedMatch(saved);
        if (mp && mp.isActive()) mp.leaveRoom();
        hostedMatchJournal = null;
        stopTicker();
        savedMatchError = '';
        activeCustomDictFile = null;
        activeMatchConfig = saved.activeMatchConfig ? { ...saved.activeMatchConfig } : { ...lastMatchConfig, ...cfg };
        activeMatchJournal = {
          version: 1,
          savedAt: Date.now(),
          config: { ...cfg },
          activeMatchConfig: { ...activeMatchConfig },
          actions: Array.isArray(saved.actions) ? [...saved.actions] : [],
          summary: buildSavedSummary(restoredState)
        };
        lastRecordedFinishKey = null;
        matchState = restoredState;
        matchIsHosted = false;
        matchIsFromRoom = false;
        updateActiveMatchJournalSummary(matchState);
        clearTransientTurnUi();
        el('board-loading')?.classList.add('hidden');
        setCommentary(null, 'Resumed your saved game.');
        renderAll();
        maybeRunAiTurn();
        ensureTickerRunning();
        return true;
      } catch {
        // Keep the save: the cause may be temporary, such as a dictionary that failed to download.
        activeMatchJournal = null;
        matchState = null;
        matchIsHosted = false;
        matchIsFromRoom = false;
        savedMatchError = 'Could not open this game. It is still saved, so check your connection and try again.';
        announceToScreenReader(savedMatchError);
        setActiveScreen('home');
        renderHomeScreen();
        return false;
      }
    };

    let restoringSavedMatch = false;
    const resumeActiveMatch = async () => {
      if (shouldOfferSavedMatch()) {
        if (restoringSavedMatch) return;
        restoringSavedMatch = true;
        try {
          await restoreSavedActiveMatch(savedActiveMatch);
        } finally {
          restoringSavedMatch = false;
        }
      } else if (matchState) {
        setActiveScreen('match');
      }
    };
    el('btn-home-resume')?.addEventListener('click', (ev) => {
      ev.stopPropagation();
      resumeActiveMatch();
    });
    window.addEventListener?.('pagehide', () => {
      if (activeMatchJournal && unsavedTickMs > 0) updateActiveMatchJournalSummary(matchState);
      else if (hostedMatchJournal) saveHostedRoom();
    });
    // A phone that was asleep or in another app comes back with a connection that may be dead.
    document.addEventListener?.('visibilitychange', () => {
      if (document.visibilityState !== 'visible') return;
      mp?.checkConnection?.();
      // Home may have been left open overnight.
      if (catalog && activeScreen === 'home') renderHomeScreen();
    });
    window.addEventListener?.('online', () => mp?.checkConnection?.());
    // Closing the page ends a live room, and the guests lose the game when the host does it.
    window.addEventListener?.('beforeunload', (ev) => {
      if (!mp?.isActive()) return;
      ev.preventDefault();
      ev.returnValue = '';
    });
    el('btn-home-resume-discard')?.addEventListener('click', (ev) => {
      ev.stopPropagation();
      if (!window.confirm(translate('Delete this saved game? You can’t get it back.'))) return;
      savedMatchError = '';
      clearSavedActiveMatch();
      renderHomeScreen();
    });
    el('home-resume-card')?.addEventListener('click', resumeActiveMatch);
    el('home-resume-card')?.addEventListener('keydown', (ev) => {
      if (ev.key === 'Enter' || ev.key === ' ') {
        ev.preventDefault();
        resumeActiveMatch();
      }
    });

    // New game sheet: opened from the Play tab's single primary button
    const closeNewGameSheet = () => closeModal('modal-new-game');
    el('btn-home-new-game')?.addEventListener('click', () => {
      renderHomeScreen();
      openModal('modal-new-game', el('btn-quick-play'));
    });

    // New game sheet Start button & 4-Band Computer Skill selector
    el('btn-quick-play')?.addEventListener('click', () => {
      closeNewGameSheet();
      startModeSession({
        ...lastMatchConfig,
        gameMode: 'STANDARD',
        mode: 'SOLO_AI',
        playerCount: 2
      });
    });
    el('btn-quick-customize')?.addEventListener('click', () => {
      closeNewGameSheet();
      openSetupModalForMode('STANDARD', lastMatchConfig.preset, { focused: false });
    });
    el('btn-new-game-custom-rules')?.addEventListener('click', () => {
      closeNewGameSheet();
      openRulesetEditor(findRulesetById(lastMatchConfig.preset) || findRulesetById('STANDARD'), { copyAsNew: true });
    });
    document.querySelectorAll('#home-skill-segmented .m3-seg-btn').forEach((btn) => {
      btn.addEventListener('click', () => {
        const lv = Number(btn.dataset.aiLevel) || 5;
        lastMatchConfig.aiLevel = lv;
        if (el('cfg-ai-level')) {
          el('cfg-ai-level').value = String(lv);
          updateAiDifficultyPreview(lv);
        }
        renderHomeScreen();
      });
    });

    // Home Action Tiles & Ruleset buttons
    const openMultiplayerModal = () => {
      closeMatchOverflowMenu();
      el('mp-error-box').classList.add('hidden');
      renderMultiplayerModal();
      openModal('modal-multiplayer');
    };
    el('btn-home-play-friends')?.addEventListener('click', openMultiplayerModal);
    el('btn-home-new-rules')?.addEventListener('click', () => {
      openRulesetEditor(findRulesetById('STANDARD'), { copyAsNew: true });
    });
    el('btn-setup-new-rules')?.addEventListener('click', () => {
      openRulesetEditor(findRulesetById('STANDARD'), { copyAsNew: true });
    });
    el('btn-setup-edit-rules')?.addEventListener('click', () => {
      const selected = findRulesetById(el('cfg-preset')?.value) || findRulesetById('STANDARD');
      openRulesetEditor(selected, { copyAsNew: !selected?.isCustom });
    });
    el('btn-mp-new-rules')?.addEventListener('click', () => {
      openRulesetEditor(findRulesetById('STANDARD'), { copyAsNew: true });
    });
    el('btn-home-rulesets-toggle')?.addEventListener('click', () => {
      showAllRulesets = !showAllRulesets;
      renderHomeScreen();
    });
    bindRulesetEditorEvents();

    el('home-language-select')?.addEventListener('change', (ev) => {
      const lang = String(ev.target.value || 'en');
      lastMatchConfig.language = lang;
      if (el('cfg-language')) el('cfg-language').value = lang;
      if (el('mp-host-language')) el('mp-host-language').value = lang;
      renderHomeScreen();
    });

    // Home In-Development Modes expanding toggle (collapsed by default)
    syncHomeInDevToggle();
    el('btn-home-in-dev-toggle')?.addEventListener('click', () => {
      homeInDevExpanded = !homeInDevExpanded;
      syncHomeInDevToggle();
    });

    // Home Mode Launcher Cards (Growing Board, FFA, Item Mode, Shifty, 6 In-Development Modes)
    document.querySelectorAll('[data-launch-mode]').forEach((btn) => {
      btn.addEventListener('click', () => {
        closeNewGameSheet();
        openSetupModalForMode(btn.dataset.launchMode, btn.dataset.launchPreset || null, { focused: true });
      });
    });

    // Compete Tab 1-Tap Daily & Solo Challenge Launches
    document.querySelectorAll('[data-quick-launch]').forEach((btn) => {
      btn.addEventListener('click', () => {
        const mode = btn.dataset.quickLaunch;
        if (mode === 'SOLITAIRE') {
          startModeSession({
            ...lastMatchConfig,
            gameMode: 'STANDARD',
            mode: 'SOLO_SOLITAIRE',
            playerCount: 1
          });
        } else {
          if (String(mode).startsWith('GRIDLOCK_')) {
            gridlockSelectedCoord = null;
            gridlockHighlightedWordKey = null;
            if (el('cfg-gridlock-size')) el('cfg-gridlock-size').value = mode;
          }
          startModeSession({
            ...lastMatchConfig,
            gameMode: mode,
            mode: 'SOLO_AI',
            playerCount: String(mode).startsWith('GRIDLOCK_') ? 1 : 2
          });
        }
      });
    });

    // Compete Tab AI Ladder CTA
    el('btn-ladder-challenge-next')?.addEventListener('click', () => {
      const beaten = new Set(browserStats.beatenLadderLevels || []);
      let nextLvl = 1;
      while (nextLvl <= 12 && beaten.has(nextLvl)) nextLvl++;
      const lvl = Math.min(nextLvl, 12);
      lastMatchConfig.aiLevel = lvl;
      if (el('cfg-ai-level')) {
        el('cfg-ai-level').value = String(lvl);
        updateAiDifficultyPreview(lvl);
      }
      startModeSession({
        ...lastMatchConfig,
        gameMode: 'STANDARD',
        mode: 'SOLO_AI',
        playerCount: 2,
        aiLevel: lvl
      });
    });

    // Tools Tab Tiles (4 unique tools matching Android Tools tab)
    el('btn-tools-lookup')?.addEventListener('click', async () => {
      await ensureLanguageLoaded(lastMatchConfig.language || 'en').catch(() => {});
      openModal('modal-lookup', el('lookup-input'));
    });
    el('btn-tools-practice')?.addEventListener('click', () => {
      startModeSession({ ...lastMatchConfig, gameMode: 'RACK_PRACTICE', subMode: 'RACK' });
    });
    el('btn-tools-guide')?.addEventListener('click', () => {
      openModal('modal-how-to-play');
    });
    el('btn-tools-dictionaries')?.addEventListener('click', () => {
      openModal('modal-dictionaries');
    });

    // Match Screen TopAppBar Back & Overflow Menu
    el('btn-back-home')?.addEventListener('click', () => setActiveScreen('home'));
    el('btn-match-menu')?.addEventListener('click', (ev) => {
      ev.stopPropagation();
      const menu = el('match-overflow-menu');
      if (!menu) return;
      const willOpen = menu.classList.contains('hidden');
      menu.classList.toggle('hidden', !willOpen);
      el('btn-match-menu')?.setAttribute('aria-expanded', willOpen ? 'true' : 'false');
    });
    document.addEventListener('click', (ev) => {
      const menu = el('match-overflow-menu');
      if (menu && !menu.classList.contains('hidden') && !ev.target?.closest?.('.overflow-menu-wrap')) {
        closeMatchOverflowMenu();
      }
    });

    // Unified Bag & Turn History modal tabs
    el('bag-tab-tiles')?.addEventListener('click', () => {
      el('bag-tab-tiles')?.classList.add('active');
      el('bag-tab-tiles')?.setAttribute('aria-selected', 'true');
      el('bag-tab-history')?.classList.remove('active');
      el('bag-tab-history')?.setAttribute('aria-selected', 'false');
      el('bag-pane-tiles')?.classList.remove('hidden');
      el('bag-pane-history')?.classList.add('hidden');
    });
    el('bag-tab-history')?.addEventListener('click', () => {
      el('bag-tab-history')?.classList.add('active');
      el('bag-tab-history')?.setAttribute('aria-selected', 'true');
      el('bag-tab-tiles')?.classList.remove('active');
      el('bag-tab-tiles')?.setAttribute('aria-selected', 'false');
      el('bag-pane-history')?.classList.remove('hidden');
      el('bag-pane-tiles')?.classList.add('hidden');
    });

    // WAI-ARIA Tablist roving Arrow/Home/End keyboard navigation
    document.querySelectorAll('[role="tablist"]').forEach((tablist) => {
      tablist.addEventListener('keydown', (ev) => {
        const tabs = Array.from(tablist.querySelectorAll('[role="tab"]:not([disabled])'))
          .filter((t) => !t.closest('.hidden'));
        if (tabs.length < 2) return;
        const idx = tabs.indexOf(document.activeElement);
        if (idx < 0) return;
        let nextIdx = -1;
        if (ev.key === 'ArrowRight' || ev.key === 'ArrowDown') nextIdx = (idx + 1) % tabs.length;
        else if (ev.key === 'ArrowLeft' || ev.key === 'ArrowUp') nextIdx = (idx - 1 + tabs.length) % tabs.length;
        else if (ev.key === 'Home') nextIdx = 0;
        else if (ev.key === 'End') nextIdx = tabs.length - 1;
        if (nextIdx >= 0) {
          ev.preventDefault();
          tabs[nextIdx].focus();
          tabs[nextIdx].click();
        }
      });
    });

    el('btn-mp-open-lobby').addEventListener('click', openRoomLobby);
    el('btn-bag').addEventListener('click', openBagModal);
    el('btn-display')?.addEventListener('click', () => {
      closeMatchOverflowMenu();
      syncDisplayModalUi();
      openModal('modal-display');
    });
    el('btn-lesson-skip')?.addEventListener('click', () => {
      endLesson();
      layoutBoardView();
    });
    el('btn-how-to-play')?.addEventListener('click', () => {
      closeMatchOverflowMenu();
      openModal('modal-how-to-play');
    });
    el('display-theme-system')?.addEventListener('click', () => setColorMode('system'));
    el('display-theme-light')?.addEventListener('click', () => setColorMode('light'));
    el('display-theme-dark')?.addEventListener('click', () => setColorMode('dark'));
    document.querySelectorAll('[data-display-preset]').forEach((btn) => {
      btn.addEventListener('click', () => applyDisplayPreset(btn.dataset.displayPreset));
    });
    el('display-easy-read')?.addEventListener('change', (ev) => {
      const enabled = Boolean(ev.target.checked);
      activeDisplayPreset = null;
      if (enabled) {
        displayPrefs = {
          ...displayPrefs,
          easyRead: true,
          highContrast: true,
          bonusPatterns: true,
          reduceMotion: true,
          showCoords: true,
          readingFont: 'HYPERLEGIBLE',
          fontScale: 1.5
        };
      } else {
        displayPrefs = {
          ...displayPrefs,
          easyRead: false,
          highContrast: false,
          bonusPatterns: false,
          reduceMotion: false
        };
      }
      saveDisplayPrefs();
      applyThemeTokens(document.documentElement.dataset.theme || 'dark');
      if (matchState?.board) renderBoardCoordinates(matchState.board.width, matchState.board.height);
    });
    el('display-high-contrast')?.addEventListener('change', (ev) => {
      activeDisplayPreset = null;
      displayPrefs.highContrast = Boolean(ev.target.checked);
      saveDisplayPrefs();
      applyThemeTokens(document.documentElement.dataset.theme || 'dark');
    });
    el('display-color-vision')?.addEventListener('change', (ev) => {
      activeDisplayPreset = null;
      displayPrefs.colorVision = String(ev.target.value || 'STANDARD');
      saveDisplayPrefs();
      applyThemeTokens(document.documentElement.dataset.theme || 'dark');
    });
    el('display-reading-font')?.addEventListener('change', (ev) => {
      activeDisplayPreset = null;
      displayPrefs.readingFont = String(ev.target.value || 'DEFAULT');
      saveDisplayPrefs();
      applyThemeTokens(document.documentElement.dataset.theme || 'dark');
    });
    el('display-show-coords')?.addEventListener('change', (ev) => {
      activeDisplayPreset = null;
      displayPrefs.showCoords = Boolean(ev.target.checked);
      saveDisplayPrefs();
      if (matchState?.board) renderBoardCoordinates(matchState.board.width, matchState.board.height);
    });
    el('display-bonus-patterns')?.addEventListener('change', (ev) => {
      activeDisplayPreset = null;
      displayPrefs.bonusPatterns = Boolean(ev.target.checked);
      saveDisplayPrefs();
      applyThemeTokens(document.documentElement.dataset.theme || 'dark');
    });
    el('display-reduce-motion')?.addEventListener('change', (ev) => {
      activeDisplayPreset = null;
      displayPrefs.reduceMotion = Boolean(ev.target.checked);
      saveDisplayPrefs();
      applyThemeTokens(document.documentElement.dataset.theme || 'dark');
    });
    document.querySelectorAll('[data-display-scale]').forEach((btn) => {
      btn.addEventListener('click', () => {
        activeDisplayPreset = null;
        const sc = Number(btn.dataset.displayScale) || 1;
        displayPrefs.fontScale = [1, 1.25, 1.5, 1.8].includes(sc) ? sc : 1;
        saveDisplayPrefs();
        applyThemeTokens(document.documentElement.dataset.theme || 'dark');
      });
    });
    el('btn-display-reset')?.addEventListener('click', () => {
      activeDisplayPreset = null;
      displayPrefs = { ...DEFAULT_DISPLAY_PREFS, easyRead: false };
      saveDisplayPrefs();
      applyThemeTokens(document.documentElement.dataset.theme || 'dark');
      if (matchState?.board) renderBoardCoordinates(matchState.board.width, matchState.board.height);
    });
    el('btn-dir-toggle')?.addEventListener('click', () => {
      if (!matchState?.board) return;
      if (!cursor) {
        const cx = Math.floor(matchState.board.width / 2);
        const cy = Math.floor(matchState.board.height / 2);
        cursor = { x: cx, y: cy, dir: 'V' };
      } else {
        cursor = { ...cursor, dir: cursor.dir === 'H' ? 'V' : 'H' };
      }
      renderBoard();
      updateActionButtons();
    });

    el('btn-play').addEventListener('click', commitPlay);
    el('btn-recall').addEventListener('click', recallDraft);
    el('btn-sort').addEventListener('click', cycleSortRack);
    el('btn-hint').addEventListener('click', requestHint);
    el('btn-swap').addEventListener('click', () => {
      if (!canHumanAct()) return;
      if (matchState.modeFamily === 'SPEED_BLITZ') {
        dispatchAction({ type: 'BLITZ_DUMP' });
        return;
      }
      clearDraft();
      selectedRackTileId = null;
      giftMode = false;
      swapMode = true;
      swapSelectedIds.clear();
      renderAll();
    });
    el('btn-swap-cancel').addEventListener('click', () => {
      swapMode = false;
      giftMode = false;
      swapSelectedIds.clear();
      renderRack();
      updateActionButtons();
    });
    el('btn-swap-confirm').addEventListener('click', confirmSwap);
    el('btn-pass').addEventListener('click', () => {
      if (canHumanAct()) dispatchAction({ type: 'PASS' });
    });
    el('btn-export-replay-html')?.addEventListener('click', () => {
      exportCurrentMatchReplay('html');
    });
    el('btn-export-replay-json')?.addEventListener('click', () => {
      exportCurrentMatchReplay('json');
    });
    el('btn-resign').addEventListener('click', () => {
      closeMatchOverflowMenu();
      if (!canHumanAct()) return;
      if (!window.confirm(translate('End / resign the current match?'))) return;
      dispatchAction({ type: 'RESIGN' });
    });

    el('btn-mode-extra').addEventListener('click', () => {
      if (!matchState) return;
      if (matchState.special?.kind === 'COOP_CROSSWORD') {
        swapMode = false;
        giftMode = !giftMode;
        renderRack();
      } else if (matchState.modeFamily === 'DAILY_PUZZLE') {
        dispatchAction({ type: 'PUZZLE_REVEAL' });
      } else if (matchState.modeFamily === 'GRIDLOCK' || matchState.modeFamily === 'DAILY_BOARD_CLEAR') {
        dispatchAction({ type: 'FINISH' });
      } else if (matchState.pendingChallenge?.canChallenge) {
        dispatchAction({ type: 'CHALLENGE' });
      }
    });
    el('btn-mode-undo').addEventListener('click', () => dispatchAction({ type: 'UNDO' }));
    el('btn-mode-reset').addEventListener('click', () => dispatchAction({ type: 'RESET' }));

    el('btn-handoff-reveal').addEventListener('click', () => {
      closeModal('modal-handoff');
    });

    el('cfg-mode').addEventListener('change', () => {
      applyModeSelectionToSeatKinds(el('cfg-mode').value, el('cfg-players')?.value || 2);
      updateSetupFieldVisibility();
    });
    el('cfg-players')?.addEventListener('change', () => {
      if (hubSelectedMode === 'GROWING_COMPETITIVE') {
        syncGrowingAiCountOptions();
        syncSeatKindsFromGrowingAiCount();
      } else if (el('cfg-mode')?.value === 'MIXED') {
        applyModeSelectionToSeatKinds('MIXED', el('cfg-players').value);
      } else if (hubSelectedMode !== 'ITEM_MODE') {
        applyModeSelectionToSeatKinds(el('cfg-mode')?.value || 'SOLO_AI', el('cfg-players').value);
      }
      updateSetupFieldVisibility();
    });
    el('cfg-growing-ai-count')?.addEventListener('change', () => {
      syncSeatKindsFromGrowingAiCount();
      updateSetupFieldVisibility();
    });
    el('cfg-player-name')?.addEventListener('input', () => {
      if (!el('cfg-seat-roster-section')?.classList.contains('hidden')) {
        const count = hubSelectedMode === 'COOP_CROSSWORD' ? 2 : (Number(el('cfg-players')?.value) || 2);
        renderSetupSeatRoster(count, {
          isGrowingComp: hubSelectedMode === 'GROWING_COMPETITIVE',
          isItemMode: hubSelectedMode === 'ITEM_MODE'
        });
      }
    });
    el('cfg-preset')?.addEventListener('change', updateSetupFieldVisibility);
    el('cfg-hard-decay').addEventListener('change', updateSetupFieldVisibility);
    el('cfg-theme-category')?.addEventListener('change', updateCustomThemeWordCount);
    el('cfg-custom-theme-words')?.addEventListener('input', updateCustomThemeWordCount);
    el('btn-cfg-item-vault-toggle')?.addEventListener('click', () => {
      const list = el('cfg-item-vault-list');
      const btn = el('btn-cfg-item-vault-toggle');
      if (!list || !btn) return;
      const willOpen = list.classList.contains('hidden');
      list.classList.toggle('hidden', !willOpen);
      btn.setAttribute('aria-expanded', willOpen ? 'true' : 'false');
    });
    el('cfg-ai-level').addEventListener('input', (ev) => updateAiDifficultyPreview(Number(ev.target.value)));

    // Shifty Mode Setup controls (matches Android ShiftyModeSetupScreen)
    document.querySelectorAll('[data-cfg-shifty-interval]').forEach((btn) => {
      btn.addEventListener('click', () => {
        cfgShiftyInterval = Number(btn.dataset.cfgShiftyInterval) || 3;
        syncCfgShiftyUi();
      });
    });
    el('cfg-shifty-lines')?.addEventListener('change', (ev) => {
      if (!ev.target.checked && el('cfg-shifty-rings') && !el('cfg-shifty-rings').checked) {
        el('cfg-shifty-rings').checked = true;
      }
      syncCfgShiftyUi();
    });
    el('cfg-shifty-rings')?.addEventListener('change', (ev) => {
      if (!ev.target.checked && el('cfg-shifty-lines') && !el('cfg-shifty-lines').checked) {
        el('cfg-shifty-lines').checked = true;
      }
      syncCfgShiftyUi();
    });
    document.querySelectorAll('[data-cfg-ring-center]').forEach((btn) => {
      btn.addEventListener('click', () => {
        cfgShiftyRingCenterOnly = btn.dataset.cfgRingCenter === 'true';
        syncCfgShiftyUi();
      });
    });

    el('cfg-custom-dict').addEventListener('change', (ev) => {
      pendingCustomDictFile = ev.target.files?.[0] || null;
    });

    el('new-match-form').addEventListener('submit', async (ev) => {
      ev.preventDefault();
      const stagedCustomDict = pendingCustomDictFile;
      closeModal('modal-new-match');
      clearPendingCustomDict();
      const rawBoardVal = String(el('cfg-board-size')?.value || '11');
      let selectedMode = hubSelectedMode === 'GRIDLOCK_MEDIUM'
        ? el('cfg-gridlock-size').value
        : hubSelectedMode;
      if (selectedMode === 'FREE_FOR_ALL' && rawBoardVal === 'GROWING') {
        selectedMode = 'FFA_GROWING';
      } else if (selectedMode === 'FFA_GROWING' && rawBoardVal !== 'GROWING') {
        selectedMode = 'FREE_FOR_ALL';
      }
      const isFfaSubmit = selectedMode === 'FREE_FOR_ALL' || selectedMode === 'FFA_GROWING';
      const isItemSubmit = selectedMode === 'ITEM_MODE';
      const isGrowingCoopSubmit = selectedMode === 'GROWING_COOPERATIVE';
      const isGrowingCompSubmit = selectedMode === 'GROWING_COMPETITIVE';
      const isCoopCrosswordSubmit = selectedMode === 'COOP_CROSSWORD';
      const presetVal = el('cfg-preset').value;
      const isShiftySubmit = selectedMode === 'SHIFTY' || (selectedMode === 'STANDARD' && presetVal === 'SHIFTY_BOARD');
      const shiftySize = Number(el('cfg-shifty-size')?.value) || 11;
      const shiftyLines = el('cfg-shifty-lines') ? Boolean(el('cfg-shifty-lines').checked) : true;
      const shiftyRings = el('cfg-shifty-rings') ? Boolean(el('cfg-shifty-rings').checked) : false;
      const rawModeVal = el('cfg-mode').value;
      const playerCountVal = isCoopCrosswordSubmit
        ? 2
        : (rawModeVal === 'SOLO_SOLITAIRE' ? 1 : Number(el('cfg-players').value));
      if (isGrowingCompSubmit) {
        syncSeatKindsFromGrowingAiCount();
      } else if (!isItemSubmit && isSeatMixableMode(selectedMode) && rawModeVal !== 'SOLO_SOLITAIRE') {
        applyModeSelectionToSeatKinds(rawModeVal, playerCountVal);
      }
      const aiLevelVal = Number(el('cfg-ai-level').value);
      const aiStyleVal = el('cfg-ai-style').value;
      const playerNameVal = el('cfg-player-name').value.trim() || 'You';
      const useCustomRoster = isSeatMixableMode(selectedMode) && rawModeVal !== 'SOLO_SOLITAIRE' && playerCountVal >= 2;
      const configuredSeats = useCustomRoster
        ? buildConfiguredSeats(playerCountVal, playerNameVal, aiLevelVal, aiStyleVal)
        : null;
      const rosterAiCount = configuredSeats
        ? configuredSeats.filter((s) => s.kind === 'AI').length
        : (isGrowingCompSubmit ? (Number(el('cfg-growing-ai-count')?.value) || 0) : 0);

      const resolvedMode = isFfaSubmit
        ? 'SOLO_AI'
        : (isGrowingCoopSubmit
          ? 'PASS_AND_PLAY'
          : (configuredSeats
            ? (rosterAiCount === 0 ? 'PASS_AND_PLAY' : 'SOLO_AI')
            : rawModeVal));

      const submitCfg = {
        gameMode: selectedMode,
        mode: resolvedMode,
        playerCount: playerCountVal,
        ...(configuredSeats ? { seats: configuredSeats, aiCount: rosterAiCount } : {}),
        preset: isShiftySubmit ? 'SHIFTY_BOARD' : presetVal,
        language: el('cfg-language').value,
        aiLevel: aiLevelVal,
        aiStyle: aiStyleVal,
        playerName: playerNameVal,
        boardSize: isShiftySubmit ? shiftySize : (Number(rawBoardVal) || 11),
        coopTarget: Number(el('cfg-coop-target').value) || 350,
        hardModeDecay: el('cfg-hard-decay').checked,
        decayStyle: el('cfg-hard-decay').checked ? (el('cfg-decay-style')?.value || 'OUTER_RING') : 'NONE',
        showAllRacks: Boolean(el('cfg-growing-show-all-racks')?.checked),
        themeCategory: el('cfg-theme-category').value,
        themeRackSize: Number(el('cfg-theme-rack').value) || 10,
        customThemeName: el('cfg-custom-theme-name')?.value?.trim() || '',
        customThemeWords: el('cfg-custom-theme-words').value.trim(),
        subMode: el('cfg-practice-sub').value,
        customDictFile: stagedCustomDict
      };
      if (isShiftySubmit) {
        const effShiftyLines = shiftyLines || !shiftyRings;
        lastShiftySetup = {
          boardSize: shiftySize,
          intervalTurns: cfgShiftyInterval,
          lineShiftsEnabled: effShiftyLines,
          ringRotationEnabled: shiftyRings,
          ringCenterOnly: cfgShiftyRingCenterOnly
        };
        submitCfg.shiftyOverrideActive = true;
        submitCfg.shiftyBoardSize = shiftySize;
        submitCfg.shiftyIntervalTurns = cfgShiftyInterval;
        submitCfg.shiftyLineShiftsEnabled = effShiftyLines;
        submitCfg.shiftyRingRotationEnabled = shiftyRings;
        submitCfg.shiftyRingCenterOnly = cfgShiftyRingCenterOnly;
      }
      await startModeSession(submitCfg);
    });

    // Multiplayer transport tabs & buttons
    ['mp-tab-relay', 'mp-tab-webrtc', 'mp-tab-local'].forEach((tabId) => {
      const btn = el(tabId);
      if (!btn) return;
      btn.addEventListener('click', () => {
        el('mp-error-box')?.classList.add('hidden');
        setMpTransportTab(btn.dataset.mpTransport || 'RELAY');
      });
    });
    setMpTransportTab(selectedMpTransport);

    el('mp-host-mode').addEventListener('change', (ev) => {
      const modeId = normalizeModeId(ev.target.value);
      const desc = catalogMode(modeId);
      el('mp-host-preset-field')?.classList.toggle('hidden', !desc?.usesPresets);
      el('mp-host-shifty-options')?.classList.toggle('hidden', modeId !== 'SHIFTY');
    });
    el('mp-shifty-lines')?.addEventListener('change', (ev) => {
      if (!ev.target.checked && el('mp-shifty-rings') && !el('mp-shifty-rings').checked) {
        el('mp-shifty-rings').checked = true;
      }
    });
    el('mp-shifty-rings')?.addEventListener('change', (ev) => {
      if (!ev.target.checked && el('mp-shifty-lines') && !el('mp-shifty-lines').checked) {
        el('mp-shifty-lines').checked = true;
      }
    });
    const toggleMpInDev = () => {
      showMpInDevModes = !showMpInDevModes;
      const fallback = catalog?.defaultModeId || 'STANDARD';
      const curHost = el('mp-host-mode')?.value || fallback;
      const curLobby = el('mp-lobby-mode')?.value || fallback;
      const nextHost = !showMpInDevModes && catalogMode(curHost)?.isInDevelopment ? fallback : curHost;
      const nextLobby = !showMpInDevModes && catalogMode(curLobby)?.isInDevelopment ? fallback : curLobby;
      refreshMultiplayerModeSelects(nextHost, nextLobby, { allowAutoExpand: false });
      if (!showMpInDevModes && mp?.isHost()) {
        const currentLobbyMode = normalizeModeId(mp.matchConfig?.gameMode);
        if (catalogMode(currentLobbyMode)?.isInDevelopment) {
          mp.updateMatchConfig(roomMatchRules(fallback, 'STANDARD'));
        }
      }
    };
    el('btn-mp-host-in-dev-toggle')?.addEventListener('click', toggleMpInDev);
    el('btn-mp-lobby-in-dev-toggle')?.addEventListener('click', toggleMpInDev);
    el('btn-mp-host').addEventListener('click', async () => {
      el('mp-error-box').classList.add('hidden');
      const displayName = el('mp-display-name').value.trim() || 'Host';
      const matchConfig = {
        ...roomMatchRules(normalizeModeId(el('mp-host-mode').value), el('mp-host-preset').value),
        language: el('mp-host-language').value,
        aiLevel: lastMatchConfig.aiLevel || 5,
        aiStyle: lastMatchConfig.aiStyle || 'BALANCED'
      };
      try {
        if (selectedMpTransport === 'WEBRTC') {
          await mp.hostDirectWebRtc({ displayName, matchConfig });
        } else if (selectedMpTransport === 'LOCAL_TAB') {
          await mp.hostLocalTabRoom({ displayName, matchConfig });
        } else {
          await mp.hostRoom({
            displayName,
            relayUrl: el('mp-relay-url').value.trim(),
            matchConfig
          });
        }
      } catch (err) {
        el('mp-error-box').textContent = err.message;
        el('mp-error-box').classList.remove('hidden');
      }
    });
    el('btn-mp-join').addEventListener('click', async () => {
      el('mp-error-box').classList.add('hidden');
      const roomCode = el('mp-join-code').value.trim().toUpperCase();
      const displayName = el('mp-display-name').value.trim() || 'Guest';
      try {
        if (selectedMpTransport === 'LOCAL_TAB') {
          await mp.joinLocalTabRoom({ roomCode, displayName });
        } else {
          await mp.joinRoom({
            roomCode,
            displayName,
            relayUrl: el('mp-relay-url').value.trim()
          });
        }
      } catch (err) {
        el('mp-error-box').textContent = err.message;
        el('mp-error-box').classList.remove('hidden');
      }
    });
    el('btn-mp-webrtc-join')?.addEventListener('click', async () => {
      el('mp-error-box').classList.add('hidden');
      try {
        await mp.joinDirectWebRtc({
          inviteCode: el('mp-webrtc-invite-input')?.value.trim() || '',
          displayName: el('mp-display-name').value.trim() || 'Guest'
        });
      } catch (err) {
        el('mp-error-box').textContent = err.message;
        el('mp-error-box').classList.remove('hidden');
      }
    });
    el('btn-mp-webrtc-copy-invite')?.addEventListener('click', () => {
      const code = el('mp-webrtc-host-invite')?.value || '';
      if (code) copyText(code, 'WebRTC invite code');
    });
    el('btn-mp-webrtc-new-invite')?.addEventListener('click', async () => {
      el('mp-error-box').classList.add('hidden');
      try {
        await mp.createDirectOfferInvite();
        showReactionToast('✓ Generated new guest invite code');
      } catch (err) {
        el('mp-error-box').textContent = err.message;
        el('mp-error-box').classList.remove('hidden');
      }
    });
    el('btn-mp-webrtc-accept-reply')?.addEventListener('click', async () => {
      el('mp-error-box').classList.add('hidden');
      const replyInp = el('mp-webrtc-host-reply-input');
      try {
        const res = await mp.acceptDirectReply(replyInp?.value || '');
        if (replyInp) replyInp.value = '';
        showReactionToast(`✓ Connecting ${res.guestName || 'guest'}…`);
      } catch (err) {
        el('mp-error-box').textContent = err.message;
        el('mp-error-box').classList.remove('hidden');
      }
    });
    el('btn-mp-webrtc-copy-reply')?.addEventListener('click', () => {
      const code = el('mp-webrtc-guest-reply')?.value || '';
      if (code) copyText(code, 'WebRTC reply code');
    });
    const updateRoomRules = () => mp.updateMatchConfig(
      roomMatchRules(normalizeModeId(el('mp-lobby-mode').value), el('mp-lobby-preset')?.value || 'STANDARD')
    );
    el('mp-lobby-mode').addEventListener('change', updateRoomRules);
    el('mp-lobby-preset')?.addEventListener('change', updateRoomRules);
    el('mp-lobby-bots').addEventListener('change', (ev) => mp.setAiFillCount(Number(ev.target.value)));
    el('btn-mp-ready').addEventListener('click', () => mp.toggleReady());
    el('btn-mp-start').addEventListener('click', async () => {
      el('mp-error-box').classList.add('hidden');
      try {
        await mp.startMatch();
      } catch (err) {
        el('mp-error-box').textContent = err.message;
        el('mp-error-box').classList.remove('hidden');
      }
    });
    el('btn-home-room-reopen')?.addEventListener('click', () => {
      const saved = loadHostedRoom();
      if (saved) reopenHostedRoom(saved);
      else renderHostedRoomCard();
    });
    el('btn-home-room-close')?.addEventListener('click', () => {
      forgetRoom(true);
      renderHostedRoomCard();
    });
    el('btn-mp-leave').addEventListener('click', () => {
      mp.leaveRoom();
      closeModal('modal-multiplayer');
    });
    el('btn-mp-copy-code').addEventListener('click', () => copyText(mp.roomCode || '', 'room code'));
    el('btn-mp-copy-link').addEventListener('click', () => {
      const url = mp.buildInviteUrl();
      if (url) copyText(url, 'invite link');
    });
    el('btn-mp-copy-inline').addEventListener('click', () => {
      const url = mp.buildInviteUrl();
      if (url) copyText(url, 'invite link');
    });
    el('mp-chat-form').addEventListener('submit', (ev) => {
      ev.preventDefault();
      const inp = el('mp-chat-input');
      if (!inp.value.trim()) return;
      mp?.sendChat(inp.value.trim());
      inp.value = '';
    });

    el('lookup-form').addEventListener('submit', async (ev) => {
      ev.preventDefault();
      const word = el('lookup-input').value.trim();
      if (!word) return;
      const out = el('lookup-result');
      out.classList.remove('valid', 'invalid');
      const useHomeLanguage = !matchState || activeScreen !== 'match';
      const selectedLang = el('home-language-select')?.value || el('cfg-language')?.value || lastMatchConfig.language || 'en';
      if (useHomeLanguage) {
        try {
          await ensureLanguageLoaded(selectedLang);
        } catch (err) {
          out.classList.add('invalid');
          out.textContent = err?.message || `Dictionary for "${selectedLang}" could not be loaded.`;
          return;
        }
      }
      const res = (useHomeLanguage && typeof wasm.lookupWordInLanguage === 'function')
        ? callJson(wasm.lookupWordInLanguage, word, selectedLang)
        : callJson(wasm.lookupWord, word);
      if (res.ok && res.valid) {
        out.classList.add('valid');
        out.textContent = `"${res.word}" is a valid word in the active dictionary.`;
      } else {
        out.classList.add('invalid');
        out.textContent = res.ok
          ? `"${res.word || word.toUpperCase()}" is not in the active dictionary.`
          : (res.error || `"${word.toUpperCase()}" could not be checked.`);
      }
    });

    document.querySelectorAll('[data-close], .modal-close').forEach((btn) => {
      btn.addEventListener('click', () => {
        const target = btn.dataset.close;
        if (target) {
          closeModal(target);
        }
      });
    });
    document.querySelectorAll('.modal-backdrop').forEach((backdrop) => {
      backdrop.addEventListener('click', (ev) => {
        if (ev.target === backdrop && backdrop.id !== 'modal-handoff') {
          closeModal(backdrop.id);
        }
      });
    });

    window.addEventListener('keydown', handleKeyDown);
  }

  function checkInviteUrlParams() {
    try {
      const params = new URLSearchParams(window.location.search);
      const localRoom = params.get('localroom');
      const room = params.get('room');
      const relay = params.get('relay');
      if (relay) el('mp-relay-url').value = relay;
      if (localRoom) {
        setMpTransportTab('LOCAL_TAB');
        el('mp-join-code').value = localRoom.toUpperCase();
        openModal('modal-multiplayer');
      } else if (room) {
        setMpTransportTab('RELAY');
        el('mp-join-code').value = room.toUpperCase();
        openModal('modal-multiplayer');
      }
    } catch {}
  }

  async function boot(api) {
    wasm = api;
    let initialThemePref = 'dark';
    try {
      const savedTheme = localStorage.getItem('cw-theme');
      if (savedTheme === 'light' || savedTheme === 'dark' || savedTheme === 'system') {
        initialThemePref = savedTheme;
      }
    } catch {}
    selectedColorMode = initialThemePref;
    document.documentElement.dataset.theme = resolveEffectiveTheme(initialThemePref);

    loadBrowserStats();
    loadDailyProgress();
    loadSavedActiveMatch();
    loadCustomRulesets();
    loadPinnedRulesets();
    loadDisplayPrefs();
    initMultiplayer();
    bindUiEvents();
    bindUiLanguageSetting();
    initBrowserHistory();
    catalog = callJson(wasm.init, Date.now());
    populateDisplayModal();
    setColorMode(initialThemePref);
    populateSetupForm();
    setActiveHomeTab('play');
    setActiveScreen('home');
    registerServiceWorker();
    await loadManifestCatalog();
    // Pre-warm default lexicon so 1-tap Quick Play and Word Lookup are instant
    await ensureLanguageLoaded(lastMatchConfig.language || 'en').catch(() => {});
    if (!await returnToRoomAfterReload()) checkInviteUrlParams();
  }

  window.cwUiLanguage = {
    translate,
    setDictionary: setUiDictionary,
    pick: pickUiLanguage,
    missing: () => Array.from(uiMissing)
  };
  applyUiLanguage();
  if (window.cwWasm) {
    boot(window.cwWasm);
  } else {
    window.addEventListener('cw-wasm-ready', (ev) => boot(ev.detail), { once: true });
  }
})();
