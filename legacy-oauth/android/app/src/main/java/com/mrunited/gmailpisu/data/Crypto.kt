package com.mrunited.gmailpisu.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object Crypto {
    private const val KEY_ALIAS = "gmailpisu_state_key_v1"
    private val random = SecureRandom()

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }

    fun base64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    fun sha256Base64Url(text: String): String =
        base64Url(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))

    private fun keystoreKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    /** Returns IV (12 byte) + ciphertext. */
    fun encryptLocal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keystoreKey())
        return cipher.iv + cipher.doFinal(plain)
    }

    fun decryptLocal(blob: ByteArray): ByteArray {
        require(blob.size > 12) { "Data lokal rusak" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE, keystoreKey(),
            GCMParameterSpec(128, blob.copyOfRange(0, 12))
        )
        return cipher.doFinal(blob.copyOfRange(12, blob.size))
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKey {
        // PBKDF2-HMAC-SHA256 manual dengan password UTF-8, persis desktop .NET.
        // PBEKeySpec Android tidak menjamin encoding char yang sama untuk non-ASCII.
        val passwordBytes = password.toByteArray(Charsets.UTF_8)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(passwordBytes, "HmacSHA256"))
        var u = mac.doFinal(salt + byteArrayOf(0, 0, 0, 1))
        val result = u.copyOf()
        repeat(iterations - 1) {
            u = mac.doFinal(u)
            for (i in result.indices) result[i] = (result[i].toInt() xor u[i].toInt()).toByte()
        }
        passwordBytes.fill(0)
        return SecretKeySpec(result, "AES")
    }

    fun exportBackup(state: AppState, password: String): String {
        require(password.length >= 8) { "Password backup minimal 8 karakter" }
        val now = Instant.now().toString()
        val plain = JSONObject().apply {
            put("format", "gmailpisu-backup")
            put("version", 1)
            put("exported_at", now)
            put("backend_url", state.backendUrl)
            put("accounts", JSONArray().apply { state.accounts.forEach { put(it.toJson()) } })
            put("settings", JSONObject().apply {
                put("unified_inbox", state.settings.unifiedInbox)
                put("block_remote_images", state.settings.blockRemoteImages)
            })
        }.toString().toByteArray(Charsets.UTF_8)

        val salt = randomBytes(16)
        val nonce = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            deriveKey(password, salt, 210000),
            GCMParameterSpec(128, nonce)
        )
        val ciphertext = cipher.doFinal(plain)
        return JSONObject().apply {
            put("format", "gmailpisu-backup-encrypted")
            put("version", 1)
            put("created_at", now)
            put("kdf", JSONObject().apply {
                put("name", "PBKDF2-HMAC-SHA256")
                put("iterations", 210000)
                put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            })
            put("cipher", JSONObject().apply {
                put("name", "AES-256-GCM")
                put("nonce", Base64.encodeToString(nonce, Base64.NO_WRAP))
                put("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            })
        }.toString(2)
    }

    fun importBackup(text: String, password: String): BackupPayload {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IllegalArgumentException("File backup tidak dikenal atau rusak")
        }
        if (root.optString("format") != "gmailpisu-backup-encrypted" || root.optInt("version") != 1) {
            throw IllegalArgumentException("Format backup tidak dikenal. Gunakan file .gmailpisu-backup.json dari Gmailpisu.")
        }
        val kdf = root.optJSONObject("kdf") ?: throw IllegalArgumentException("File backup tidak lengkap")
        val cipherObj = root.optJSONObject("cipher") ?: throw IllegalArgumentException("File backup tidak lengkap")
        if (kdf.optString("name") != "PBKDF2-HMAC-SHA256" || cipherObj.optString("name") != "AES-256-GCM") {
            throw IllegalArgumentException("Metode enkripsi backup tidak dikenal")
        }
        val iterations = kdf.optInt("iterations", 0)
        require(iterations in 100000..2000000) { "Parameter backup tidak wajar" }
        val salt = Base64.decode(kdf.optString("salt"), Base64.DEFAULT)
        val nonce = Base64.decode(cipherObj.optString("nonce"), Base64.DEFAULT)
        val ciphertext = Base64.decode(cipherObj.optString("ciphertext"), Base64.DEFAULT)
        val plainBytes = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                deriveKey(password, salt, iterations),
                GCMParameterSpec(128, nonce)
            )
            cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            throw IllegalArgumentException("Password backup salah atau file rusak")
        }
        val plain = JSONObject(String(plainBytes, Charsets.UTF_8))
        if (plain.optString("format") != "gmailpisu-backup" || plain.optInt("version") != 1) {
            throw IllegalArgumentException("Isi backup tidak dikenal")
        }
        val arr = plain.optJSONArray("accounts") ?: JSONArray()
        val accounts = buildList {
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(Account.fromJson(it)) }
        }.filter { it.email.isNotBlank() && it.refreshToken.isNotBlank() }
        val s = plain.optJSONObject("settings") ?: JSONObject()
        return BackupPayload(
            backendUrl = plain.optString("backend_url"),
            accounts = accounts,
            settings = AppSettings(
                unifiedInbox = s.optBoolean("unified_inbox", false),
                blockRemoteImages = s.optBoolean("block_remote_images", true)
            ),
            exportedAt = plain.optString("exported_at")
        )
    }
}
