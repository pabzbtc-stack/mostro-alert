package com.pabz.mostroalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CryptoTest {
    @Test fun nip06Vector() {
        val phrase = "leader monkey parrot ring guide accident before fence cannon height naive bean"
        assertNull(Bip39.problem(phrase))
        val node = Bip32.master(Bip39.seed(phrase)).derive("m/44'/1237'/0'/0/0")
        assertEquals("7f7ff03d123792d6ac594bfa67bf6d0c0ab55b6b1fdb6249303fe861f1ccba9a", node.key.hex())
        assertEquals("17162c921dc4d2518f9a101db33695df1afb56ab82f5ff3e5da6eec3ca5cd917", Secp256k1.xOnly(node.key).hex())
    }

    @Test fun nip06Vector24() {
        val phrase = "what bleak badge arrange retreat wolf trade produce cricket blur garlic valid proud rude strong choose busy staff weather area salt hollow arm fade"
        assertNull(Bip39.problem(phrase))
        val node = Bip32.master(Bip39.seed(phrase)).derive("m/44'/1237'/0'/0/0")
        assertEquals("c15d739894c81a2fcfd3a2df85a0d2c0dbc47a280d092799f144d73d7ae78add", node.key.hex())
        assertEquals("d41b22899549e1f3d335a31002cfd382174006e166d3e658e3a5eecdb6463573", Secp256k1.xOnly(node.key).hex())
    }

    @Test fun bip39Checksum() {
        assertEquals("checksum", Bip39.problem("leader monkey parrot ring guide accident before fence cannon height naive leader"))
        assertEquals("xyz", Bip39.problem("leader monkey parrot ring guide accident before fence cannon height naive xyz"))
        assertEquals("count", Bip39.problem("leader monkey parrot"))
    }

    @Test fun nip44ConversationKey() {
        assertEquals(
            "3dfef0ce2a4d80a25e7a328accf73448ef67096f65f79588e358d9a0eb9013f1",
            Nip44.conversationKey(
                "315e59ff51cb9209768cf7da80791ddcaae56ac9775eb25b6dee1234bc5d2268".unhex(),
                "c2f9d9948dc8c7c38321e4b85c8558872eafa0641cd269db76848a6073e69133".unhex()
            ).hex()
        )
    }

    @Test fun nip44Decrypt() {
        val sec1 = "0000000000000000000000000000000000000000000000000000000000000001".unhex()
        val sec2 = "0000000000000000000000000000000000000000000000000000000000000002".unhex()
        val ck = Nip44.conversationKey(sec1, Secp256k1.xOnly(sec2))
        assertEquals("c41c775356fd92eadc63ff5a0dc1da211b268cbea22316767095b2871ea1412d", ck.hex())
        // simétrica: la otra parte obtiene la misma clave
        assertEquals(ck.hex(), Nip44.conversationKey(sec2, Secp256k1.xOnly(sec1)).hex())
        assertEquals("a", Nip44.decrypt("AgAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABee0G5VSK0/9YypIObAtDKfYEAjD35uVkHyB0F4DwrcNaCXlCWZKaArsGrY6M9wnuTMxWfp1RTN9Xga8no+kF5Vsb", ck))
    }

    @Test fun nip44DecryptUnicode() {
        val ck = Nip44.conversationKey(
            "8f40e50a84a7462e2b8d24c28898ef1f23359fff50d8c509e6fb7ce06e142f9c".unhex(),
            Secp256k1.xOnly("b9b0a1e9cc20100c5faa3bbe2777303d25950616c4c6a3fa2e3e046f936ec2ba".unhex())
        )
        assertEquals("d5a2f879123145a4b291d767428870f5a8d9e5007193321795b40183d4ab8c2b", ck.hex())
        assertEquals(
            "ability\uD83E\uDD1D\u7684 \u023A\u023E",
            Nip44.decrypt("ArIJia3D3cQc0sQ1lSwNWakTFdjFIY1QQFc/w3SVQ6yvbG2S0x4Yu86QGwPTy7mP3961I1XqB6SFFTzqDZZavhxoWMj7mEVGMQIsh2RLWI5EYQaQDIePSnXPlzf7CIt+voTD", ck)
        )
    }
}
