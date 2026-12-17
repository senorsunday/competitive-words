package com.competitivewords.core.lexicon

import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.tiles.LanguageRegistry
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.security.MessageDigest

/**
 * JVM I/O and binary pack loader/exporter for [SingleLexicon].
 * Pure-Kotlin trie, validation, and plaintext parsing live in `LexiconCore.kt` so `:web` (Kotlin/Wasm)
 * shares the exact same dictionary engine.
 */
object LexiconLoader {
    private const val BINARY_MAGIC = 0x43574C58 // "CWLX"
    const val MAX_STREAM_BYTES = 32 * 1024 * 1024 // 32 MiB hard cap
    const val MAX_LEXICON_WORDS = LexiconTextParser.MAX_LEXICON_WORDS
    const val MAX_WORD_LENGTH = LexiconTextParser.MAX_WORD_LENGTH
    private const val MAX_INITIAL_COLLECTION_CAPACITY = 65_536
    private const val MIN_BINARY_ENTRY_BYTES = 7 // 1-byte prefixLen + 2-byte UTF len + 4-byte rank

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            total += n
            require(total <= maxBytes) { "Lexicon stream exceeds maximum size of $maxBytes bytes" }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun computeCanonicalSha256(sortedWords: List<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(8192)
        var pos = 0

        fun flush() {
            if (pos > 0) {
                md.update(buf, 0, pos)
                pos = 0
            }
        }

        fun appendByte(b: Int) {
            if (pos >= buf.size) flush()
            buf[pos++] = b.toByte()
        }

        for (i in sortedWords.indices) {
            if (i > 0) appendByte('\n'.code)
            val word = sortedWords[i]
            var isPureAscii = true
            for (cIdx in 0 until word.length) {
                val ch = word[cIdx].code
                if (ch >= 0x80) {
                    isPureAscii = false
                    break
                }
            }
            if (isPureAscii) {
                if (pos + word.length > buf.size) flush()
                if (word.length <= buf.size) {
                    for (cIdx in 0 until word.length) {
                        buf[pos++] = word[cIdx].code.toByte()
                    }
                } else {
                    flush()
                    md.update(word.toByteArray(Charsets.UTF_8))
                }
            } else {
                flush()
                md.update(word.toByteArray(Charsets.UTF_8))
            }
        }
        flush()
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Loads a plaintext word list (one word per line; optional "WORD rank" format).
     * Uses zero-regex parsing and streaming SHA-256 so 170K+ word lists load quickly on mobile.
     */
    fun loadFromText(
        id: String,
        languageCode: String,
        displayName: String,
        text: String,
        isUserImported: Boolean = false
    ): SingleLexicon {
        return loadFromLines(id, languageCode, displayName, text.lineSequence(), isUserImported)
    }

    private fun loadFromLines(
        id: String,
        languageCode: String,
        displayName: String,
        lines: Sequence<String>,
        isUserImported: Boolean
    ): SingleLexicon {
        val parsed = LexiconTextParser.parseLines(languageCode, lines)
        val ref = LexiconRef(
            id = id,
            languageCode = parsed.profile.code,
            displayName = displayName,
            sha256 = computeCanonicalSha256(parsed.sortedWords),
            isUserImported = isUserImported
        )
        return SingleLexicon(
            ref = ref,
            language = parsed.profile,
            words = parsed.wordRanks.keys,
            wordRanks = parsed.wordRanks
        )
    }

    /**
     * Exports a SingleLexicon to a compact prefix-compressed binary (.dawg/.cwlx) representation.
     */
    fun exportBinary(lexicon: SingleLexicon): ByteArray {
        val sorted = lexicon.words.sorted()
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        dos.writeInt(BINARY_MAGIC)
        dos.writeShort(1) // format version
        dos.writeUTF(lexicon.language.code)
        dos.writeInt(sorted.size)
        var prev = ""
        for (word in sorted) {
            var prefixLen = 0
            val maxPrefix = minOf(prev.length, word.length, 255)
            while (prefixLen < maxPrefix && prev[prefixLen] == word[prefixLen]) {
                prefixLen++
            }
            dos.writeByte(prefixLen)
            dos.writeUTF(word.substring(prefixLen))
            dos.writeInt(lexicon.rankOf(word))
            prev = word
        }
        dos.flush()
        return baos.toByteArray()
    }

    /**
     * Loads a compact prefix-compressed binary lexicon (.dawg / .cwlx) or plaintext stream.
     */
    fun loadFromStream(
        id: String,
        languageCode: String,
        displayName: String,
        input: InputStream,
        isUserImported: Boolean = false
    ): SingleLexicon {
        val bytes = readBoundedBytes(input, MAX_STREAM_BYTES)
        if (bytes.size >= 4) {
            val magic = ((bytes[0].toInt() and 0xFF) shl 24) or
                ((bytes[1].toInt() and 0xFF) shl 16) or
                ((bytes[2].toInt() and 0xFF) shl 8) or
                (bytes[3].toInt() and 0xFF)
            if (magic == BINARY_MAGIC) {
                val bais = bytes.inputStream()
                val dis = DataInputStream(bais)
                dis.readInt() // magic
                val version = dis.readUnsignedShort()
                require(version == 1) { "Unsupported binary lexicon version $version" }
                val langCode = dis.readUTF()
                require(langCode.length <= 24) { "Invalid language code length in binary lexicon" }
                val count = dis.readInt()
                val remainingBytes = bais.available()
                val maxPossibleEntries = remainingBytes / MIN_BINARY_ENTRY_BYTES
                require(count in 0..MAX_LEXICON_WORDS && count <= maxPossibleEntries) {
                    "Invalid binary lexicon word count: $count"
                }
                val profile = LanguageRegistry.get(langCode.ifEmpty { languageCode })
                val initCap = minOf(count, MAX_INITIAL_COLLECTION_CAPACITY)
                val ranks = HashMap<String, Int>(initCap * 4 / 3 + 16)
                val sortedWords = ArrayList<String>(initCap)
                var prev = ""
                repeat(count) {
                    val prefixLen = dis.readUnsignedByte()
                    require(prefixLen <= prev.length) {
                        "Invalid binary lexicon prefix length $prefixLen for previous length ${prev.length}"
                    }
                    val suffix = dis.readUTF()
                    require(suffix.length <= MAX_WORD_LENGTH) { "Binary lexicon suffix exceeds limit" }
                    val rank = dis.readInt()
                    val word = prev.substring(0, prefixLen) + suffix
                    require(word.length in 1..MAX_WORD_LENGTH) { "Binary lexicon word length out of bounds" }
                    ranks[word] = rank
                    sortedWords.add(word)
                    prev = word
                }
                val ref = LexiconRef(
                    id = id,
                    languageCode = profile.code,
                    displayName = displayName,
                    sha256 = computeCanonicalSha256(sortedWords),
                    isUserImported = isUserImported
                )
                return SingleLexicon(ref = ref, language = profile, words = ranks.keys, wordRanks = ranks)
            }
        }
        BufferedReader(InputStreamReader(bytes.inputStream(), Charsets.UTF_8)).use { reader ->
            return loadFromLines(id, languageCode, displayName, reader.lineSequence(), isUserImported)
        }
    }
}
