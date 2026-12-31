# Competitive Words

A configurable crossword-style word board game supporting local and remote peer-to-peer multiplayer, AI opponents, flexible board topologies, and multi-language lexicons.

## Language

### Match & Configuration

**Match**:
A single game played by 2–4 Players under a fixed Ruleset, from initial draw through final scoring.
_Avoid_: Game, room, session

**Ruleset**:
A reusable configuration specifying a Match's Board, Bonus Squares, Tile Bag, Rack rules, Turn Timer, Lexicons, and Word Overrides.
_Avoid_: Config, settings, template, preset

**Player**:
A participant in a Match, either a human (local or connected peer) or an AI Player.

**Player Profile**:
A local device identity consisting of a display name, avatar badge, and persistent cryptographic keypair used to sign Turns and recognize returning peers across Matches.
_Avoid_: Account, user

**AI Player**:
A computer-controlled Player occupying a seat in a local or P2P Match, assigned a difficulty level from 1 to 12 (plus an optional playstyle: Balanced, Bold, Careful, or Wordsmith) and bounded by a per-turn compute budget.
_Avoid_: Bot, CPU, NPC

**Lobby**:
The pre-Match staging state where Peers connect, verify Lexicon Pack checksums, receive the Host's Ruleset, assign human and AI Player seats, and perform initial Tile Bag encryption.
_Avoid_: Waiting room, party

**Turn**:
A single Player action during a Match: placing one or more Tiles to form valid words, performing a Tile Swap, passing, or resigning.
_Avoid_: Move, play, round

**Tile Swap**:
A Turn in which a Player returns one or more Rack Tiles to the Tile Bag, triggers a joint re-shuffle with peers, and draws an equal number of replacement Tiles.
_Avoid_: Exchange, trade, redraw

**Full-Rack Bonus**:
Extra points (default +50, configurable) awarded when a Player places every Tile from a full Rack in a single Turn.
_Avoid_: Bingo, sweep

**Match Clock**:
An optional Ruleset time constraint operating as either a Per-Turn Timer (auto-pass on expiry) or a Chess Clock (total time budget per Player with configurable overtime penalty or forfeit).
_Avoid_: Countdown, timeout

### Board & Tiles

**Board**:
The two-dimensional grid of Squares (from 4×4 up to 100×100) onto which Tiles are played.

**Board Topology**:
The edge-wrapping mode of a Board, formed by independent horizontal and vertical wrap toggles: Flat, Horizontal Wrap, Vertical Wrap, or Torus (both axes wrap).
_Avoid_: Board shape, wrap mode

**Start Zone**:
The central anchor area of a Board (1×1, 2×1, 1×2, or 2×2 depending on odd/even dimensions) that the opening word of a Match must cover at least one square of.
_Avoid_: Center star, origin square

**Bonus Square**:
A Board square that multiplies the score of a Tile placed on it (Letter Multiplier) or every word formed through it (Word Multiplier) on the turn it is first covered.
_Avoid_: Premium square, special square, powerup

**Bonus Layout**:
The spatial placement of Bonus Squares on a Board, generated via Scaled Classic, Repeating Geometric Pattern, 4-Way Symmetric Random, or Fully Random rules.
_Avoid_: Board pattern, multiplier map

**Tile**:
A playable piece carrying a Symbol (or Blank) and a Point Value, drawn from the Tile Bag onto a Player's Rack and placed onto a Board square.

**Symbol**:
The letter or grapheme printed on a Tile, following each active language's standard diacritic rules (with optional digraphs such as `CH`/`LL`/`RR` split into single letters by default in mixed-language Matches).
_Avoid_: Character, letter, glyph

**Blank**:
A wildcard Tile worth 0 points whose Symbol is assigned when placed on the Board, choosing from any Symbol in the Match's active Tile Bag.
_Avoid_: Wildcard, joker

**Tile Bag**:
The concealed, jointly encrypted supply of undrawn Tiles from which Players draw onto their Racks without any peer knowing the order or contents of undrawn Tiles.
_Avoid_: Deck, pool, pile

**Tile Distribution**:
The mapping of each Symbol (and Blank) to its Tile count and Point Value within a Ruleset; automatically merged when multiple languages are active and editable per Symbol.
_Avoid_: Letter distribution, tile set

**Rack**:
A Player's private holder of Tiles available to play on their turn.
_Avoid_: Hand, tray, dock

### Lexicons & Validation

**Lexicon**:
A language-specific word list used to validate words formed during a Match; when multiple Lexicons are active, a word is accepted if it appears in at least one active Lexicon (subject to Word Overrides).
_Avoid_: Dictionary, wordlist

**Lexicon Pack**:
A distributable or user-imported Lexicon file (bundled, downloaded on demand, or imported locally) identified by a cryptographic checksum so all peers verify identical word lists before a Match starts.
_Avoid_: Dictionary pack, language bundle

**Word Override**:
A Ruleset rule that explicitly permits a word absent from the active Lexicons (Added Word) or rejects a word present in them (Banned Word).
_Avoid_: Whitelist, blacklist, custom word

**Word Override List**:
A reusable named collection of Added Words and Banned Words that can be attached to a Ruleset and synced to all peers at Match start.
_Avoid_: House list, custom list

**Override Lock**:
A pre-Match Ruleset option (off by default) that freezes Word Overrides once a Match begins; when disabled before the Match, human Players may unanimously approve additions or bans for future turns.
_Avoid_: Rule freeze, dictionary lock

### Modes, Progression & Sharing

**Duplicate Mode**:
A zero-luck tournament variant in which the human Player and an AI Player play from the exact same Board and exact same Rack each round, tracking cumulative score and efficiency percentage while advancing the higher-scoring play onto the shared master Board.

**Daily Challenge**:
A deterministic single-player Match seeded from the current ISO calendar date (`YYYY-MM-DD`) so every Player faces the identical Board, Ruleset, tile draw sequence, and AI opponent, tracking cumulative completions and personal best scores without FOMO streaks.

**AI Ladder**:
A persistent progression tracker recording which of the 12 AI Player difficulty levels (`Lv. 1` through `Lv. 12`) a Player Profile has defeated.

**Series**:
A multi-Match competition against an opponent (such as a Best-of-3 Series, first to 2 wins) tracking Match wins, losses, and draws across consecutive rematches.

**Board Theme**:
A selectable visual palette for the Board grid and Bonus Squares (for example Classic Ivory, Emerald Felt, Walnut Study, Ocean Slate, High-Contrast Ink, or Royal Slate), unlockable via Achievements and synchronized to Local Wi-Fi Web Host browsers.

**Tile Theme**:
An independently selectable visual palette for Tile faces, letter ink, and borders (for example Classic Ivory, Warm Wood, High-Contrast Pure, Slate Dark, or Ocean Porcelain), decoupled from the Board Theme and synchronized to Local Wi-Fi Web Host browsers.

**Achievement**:
A milestone badge tracked against a Player Profile's cumulative history, displaying partial progress bars until unlocked and optionally unlocking cosmetic rewards such as Board Themes. A Match in which the Player took a hint contributes nothing; another Player's hint on a shared device doesn't matter.

**Share Card**:
A spoiler-free text summary of a finished Match or Daily Challenge containing ranked scores, best word score, turn count, and a downsampled 5×5 emoji heat grid of the final Board.

**Local Wi-Fi Web Host**:
An embedded HTTP and Server-Sent Events server running on the host Android device (backed by a foreground service) that lets friends on the same Wi-Fi network join a Match from any phone or desktop web browser via a QR code or LAN URL with no app installation.

