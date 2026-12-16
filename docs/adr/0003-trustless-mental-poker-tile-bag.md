---
status: accepted
---
# Trustless Mental-Poker Protocol for the Tile Bag

Because Competitive Words is designed for competitive play where neither the Tile Bag nor opponent Racks should be readable by any peer, we rejected a host-authoritative tile dealer in favor of a trustless cryptographic Mental Poker protocol. All peers jointly shuffle and apply commutative per-slot encryption to the Tile Bag at Match setup (and on tile swaps), decrypting each drawn tile exclusively to the drawing player by releasing per-slot decryption keys from the other peers.

## Considered Options

- **Host-Authoritative**: Simple and tolerant of peer drops, but a modified host client can inspect undrawn tiles in memory.
- **Trustless Mental Poker (chosen)**: Prevents any single peer from peeking at undrawn tiles or opponent racks, using fast elliptic-curve commutative masking so large Tile Bags (for boards up to 100×100) stay responsive.

## Consequences

- Drawing or swapping tiles requires all active peers to be online to contribute decryption/shuffle steps; if any peer disconnects, the Match automatically pauses until they reconnect.
- In 3–4 Player Matches, a voluntarily resigning player publishes their remaining per-slot Tile Bag keys so the Match continues; permanent abandonment without resignation forces Match termination.
- AI Players in P2P Matches run on a designated runner peer shown transparently in the Lobby; that device holds the AI's Rack in memory but still cannot inspect human Racks or undrawn Tiles.
- Every Turn, score, and word validation is verified deterministically by every peer against the Ed25519-signed Match log.
- Every bag step (each shuffle, lock, and swap re-mask) is broadcast with a non-interactive zero-knowledge proof that every peer checks before going on: a shuffle proof (Terelius–Wikström permutation commitments, Fiat–Shamir) that the deck is the previous one permuted under one exponent, and batched Schnorr proofs that each locked or re-masked slot is a power of the same slot before. So no peer can add, drop, or duplicate tiles while it holds the deck, and a failed proof stops the setup or swap. A proof adds about 0.5 KB per tile to its step and takes a few milliseconds per tile to check, so very large custom bags (thousands of tiles) set up slowly and may exceed the transport frame limits.
