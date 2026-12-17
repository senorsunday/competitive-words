package com.competitivewords.core

import com.competitivewords.core.crypto.BackupKeyCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupKeyCipherTest {
    private val priv = "11".repeat(32)
    private val pub = "ab".repeat(32)

    @Test
    fun sealedKeyOpensWithTheSamePassphrase() {
        val sealed = BackupKeyCipher.seal(priv, pub, "correct horse".toCharArray(), iterations = 100_000)
        assertTrue(BackupKeyCipher.isSealed(sealed))
        assertTrue(priv !in sealed)
        assertEquals(priv, BackupKeyCipher.open(sealed, pub, "correct horse".toCharArray()))
    }

    @Test
    fun wrongPassphraseOrOtherPublicKeyIsRejected() {
        val sealed = BackupKeyCipher.seal(priv, pub, "pw-one".toCharArray(), iterations = 100_000)
        try {
            BackupKeyCipher.open(sealed, pub, "pw-two".toCharArray())
            fail("wrong passphrase accepted")
        } catch (_: BackupKeyCipher.WrongPassphraseException) {
        }
        try {
            BackupKeyCipher.open(sealed, "cd".repeat(32), "pw-one".toCharArray())
            fail("key accepted with a different public key")
        } catch (_: BackupKeyCipher.WrongPassphraseException) {
        }
    }

    @Test
    fun eachSealUsesFreshSaltAndIv() {
        val a = BackupKeyCipher.seal(priv, pub, "pw".toCharArray(), iterations = 100_000)
        val b = BackupKeyCipher.seal(priv, pub, "pw".toCharArray(), iterations = 100_000)
        assertNotEquals(a, b)
    }

    @Test(expected = IllegalArgumentException::class)
    fun malformedInputIsRejected() {
        BackupKeyCipher.open("cwk1:5:AA:BB:CC", pub, "pw".toCharArray())
    }
}
