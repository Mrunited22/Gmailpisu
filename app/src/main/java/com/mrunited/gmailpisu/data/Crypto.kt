package com.mrunited.gmailpisu.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Enkripsi lokal (Android Keystore) dan format backup bersama
 * Android + Desktop (lihat shared/SPEC.md):
 * amplop JSON, PBKDF2-HMAC-SHA256 210.000 iterasi, salt 16 byte,
 * AES-256-GCM nonce 12 byte, ciphertext+tag base64.
 * Isi backup versi 2: daftar akun + App Password.
 */
object Crypto {
    private const val KEY_ALIAS = "gmailpisu_state_key_v1"
    const val BACKUP_ITERATIONS = 210000
    const val MIN_PASSWORD_LENGTH = 8
    private val random = SecureRandom()

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }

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

    /** Hasil: IV (12 byte) + ciphertext. */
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
        require(password.length >= MIN_PASSWORD_LENGTH) {
            "Password backup minimal $MIN_PASSWORD_LENGTH karakter"
        }
        val now = Instant.now().toString()
        val plain = JSONObject().apply {
            put("format", "gmailpisu-backup")
            put("version", 2)
            put("exported_at", now)
            put("accounts", JSONArray().apply {
                state.accounts.sortedBy { it.sortOrder }.forEach { put(it.toJson()) }
            })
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
            deriveKey(password, salt, BACKUP_ITERATIONS),
            GCMParameterSpec(128, nonce)
        )
        val ciphertext = cipher.doFinal(plain)
        return JSONObject().apply {
            put("format", "gmailpisu-backup-encrypted")
            put("version", 1)
            put("created_at", now)
            put("kdf", JSONObject().apply {
                put("name", "PBKDF2-HMAC-SHA256")
                put("iterations", BACKUP_ITERATIONS)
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
            throw IllegalArgumentException(
                "Format backup tidak dikenal. Gunakan file .gmailpisu-backup.json dari Gmailpisu."
            )
        }
        val kdf = root.optJSONObject("kdf")
            ?: throw IllegalArgumentException("File backup tidak lengkap")
        val cipherObj = root.optJSONObject("cipher")
            ?: throw IllegalArgumentException("File backup tidak lengkap")
        if (kdf.optString("name") != "PBKDF2-HMAC-SHA256" ||
            cipherObj.optString("name") != "AES-256-GCM"
        ) {
            throw IllegalArgumentException("Metode enkripsi backup tidak dikenal")
        }
        val iterations = kdf.optInt("iterations", 0)
        require(iterations in 100000..2000000) { "Parameter backup tidak wajar" }
        val salt = Base64.decode(kdf.optString("salt"), Base64.DEFAULT)
        val nonce = Base64.decode(cipherObj.optString("nonce"), Base64.DEFAULT)
        val ciphertext = Base64.decode(cipherObj.optString("ciphertext"), Base64.DEFAULT)
        require(salt.size == 16 && nonce.size == 12 && ciphertext.size > 16) {
            "File backup rusak"
        }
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
        if (plain.optString("format") != "gmailpisu-backup") {
            throw IllegalArgumentException("Isi backup tidak dikenal")
        }
        if (plain.optInt("version") == 1) {
            throw IllegalArgumentException(
                "Ini backup Gmailpisu versi lama (OAuth). " +
                    "Versi IMAP memakai backup baru berisi App Password, " +
                    "jadi tambahkan akun dulu lalu export backup baru."
            )
        }
        if (plain.optInt("version") != 2) {
            throw IllegalArgumentException("Versi isi backup tidak didukung aplikasi ini")
        }
        val arr = plain.optJSONArray("accounts") ?: JSONArray()
        val accounts = buildList {
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(Account.fromJson(it)) }
        }.filter { it.email.isNotBlank() && it.appPassword.isNotBlank() }
        val s = plain.optJSONObject("settings") ?: JSONObject()
        return BackupPayload(
            accounts = accounts,
            settings = AppSettings(
                unifiedInbox = s.optBoolean("unified_inbox", true),
                blockRemoteImages = s.optBoolean("block_remote_images", true)
            ),
            exportedAt = plain.optString("exported_at")
        )
    }

    /**
     * Gabungkan hasil import ke state lokal. Default akun email yang sama
     * mempertahankan App Password lokal; [replacePasswords] true mengganti
     * dengan yang dari file (pilihan eksplisit pengguna).
     */
    fun merge(state: AppState, payload: BackupPayload, replacePasswords: Boolean): Pair<AppState, MergeResult> {
        val accounts = state.accounts.toMutableList()
        var added = 0
        var kept = 0
        var replaced = 0
        for (incoming in payload.accounts) {
            val idx = accounts.indexOfFirst { it.email.equals(incoming.email, ignoreCase = true) }
            if (idx < 0) {
                accounts.add(incoming.copy(sortOrder = accounts.size))
                added++
            } else if (replacePasswords) {
                accounts[idx] = accounts[idx].copy(
                    appPassword = incoming.appPassword,
                    name = incoming.name.ifBlank { accounts[idx].name }
                )
                replaced++
            } else {
                kept++
            }
        }
        val merged = state.copy(
            accounts = accounts.sortedBy { it.sortOrder },
            settings = if (state.accounts.isEmpty()) payload.settings else state.settings
        )
        return merged to MergeResult(added, kept, replaced)
    }
}
