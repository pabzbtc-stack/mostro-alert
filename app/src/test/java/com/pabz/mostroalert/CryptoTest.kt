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

    @Test fun nip44EncryptVector() {
        val ck = Nip44.conversationKey(
            "0000000000000000000000000000000000000000000000000000000000000001".unhex(),
            Secp256k1.xOnly("0000000000000000000000000000000000000000000000000000000000000002".unhex())
        )
        val nonce = "0000000000000000000000000000000000000000000000000000000000000001".unhex()
        assertEquals(
            "AgAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABee0G5VSK0/9YypIObAtDKfYEAjD35uVkHyB0F4DwrcNaCXlCWZKaArsGrY6M9wnuTMxWfp1RTN9Xga8no+kF5Vsb",
            Nip44.encrypt("a", ck, nonce)
        )
        val long = "x".repeat(300)
        assertEquals(long, Nip44.decrypt(Nip44.encrypt(long, ck), ck))
    }

    @Test fun bip340Vectors() {
        val sig0 = Secp256k1.schnorrSign(ByteArray(32), "0000000000000000000000000000000000000000000000000000000000000003".unhex(), ByteArray(32))
        assertEquals("e907831f80848d1069a5371b402410364bdf1c5f8307b0084c55f1ce2dca821525f66a4a85ea8b71e482a74f382d2ce5ebeee8fdb2172f477df4900d310536c0", sig0.hex())
        val priv1 = "b7e151628aed2a6abf7158809cf4f3c762e7160f38b4da56a784d9045190cfef".unhex()
        assertEquals("dff1d77f2a671c5f36183726db2341be58feae1da2deced843240f7b502ba659", Secp256k1.xOnly(priv1).hex())
        val msg1 = "243f6a8885a308d313198a2e03707344a4093822299f31d0082efa98ec4e6c89".unhex()
        val sig1 = Secp256k1.schnorrSign(msg1, priv1, "0000000000000000000000000000000000000000000000000000000000000001".unhex())
        assertEquals("6896bd60eeae296db48a229ff71dfe071bde413e6d43f917dc8dcf8c78de33418906d11ac976abccb20b091292bff4ea897efcb639ea871cfa95f6de339e4b0a", sig1.hex())
        assertEquals(true, Secp256k1.schnorrVerify(msg1, Secp256k1.xOnly(priv1), sig1))
        val random = Secp256k1.schnorrSign(msg1, priv1)
        assertEquals(true, Secp256k1.schnorrVerify(msg1, Secp256k1.xOnly(priv1), random))
    }

    @Test fun nostrEventId() {
        // Serialización NIP-01 y PoW NIP-13.
        val priv = "0000000000000000000000000000000000000000000000000000000000000003".unhex()
        val ev = Nostr.sign(priv, 14, listOf(listOf("p", "ab")), "hola \"/\n", 1700000000, difficulty = 8)
        assertEquals(true, ev.id.startsWith("00"))
        assertEquals(true, Secp256k1.schnorrVerify(ev.id.unhex(), Secp256k1.xOnly(priv), ev.sig.unhex()))
        // Id NIP-01 recalculado a mano.
        val ser = "[0,\"" + ev.pubkey + "\",1700000000,14," + Json.str(ev.tags) + "," + Json.str(ev.content) + "]"
        val md = java.security.MessageDigest.getInstance("SHA-256").digest(ser.toByteArray())
        assertEquals(md.hex(), ev.id)
        assertEquals("[\"a\\\"b\",1,null,{\"k\":\"x/y\"}]", Json.str(listOf("a\"b", 1, null, linkedMapOf("k" to "x/y"))))
    }
}
