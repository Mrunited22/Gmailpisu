#!/usr/bin/env node
// Uji independen format backup Gmailpisu v2 + logika deteksi OTP.
// Implementasi ketiga (Node crypto), bukan kode Android/desktop,
// untuk membuktikan format shared/SPEC.md benar-benar lintas platform.
//
// Pakai:
//   node uji-format-backup.js                 -> uji OTP + roundtrip sendiri
//   node uji-format-backup.js import <file> <password>
//   node uji-format-backup.js export <file> <password>
"use strict";
const crypto = require("crypto");
const fs = require("fs");

const ITERATIONS = 210000;

function exportBackup(accounts, password) {
  if (password.length < 8) throw new Error("password backup minimal 8 karakter");
  const now = new Date().toISOString().replace(/\.\d+Z$/, "Z");
  const plain = Buffer.from(JSON.stringify({
    format: "gmailpisu-backup",
    version: 2,
    exported_at: now,
    accounts,
    settings: { unified_inbox: true, block_remote_images: true },
  }), "utf8");
  const salt = crypto.randomBytes(16);
  const nonce = crypto.randomBytes(12);
  const key = crypto.pbkdf2Sync(password, salt, ITERATIONS, 32, "sha256");
  const cipher = crypto.createCipheriv("aes-256-gcm", key, nonce);
  const ciphertext = Buffer.concat([cipher.update(plain), cipher.final(), cipher.getAuthTag()]);
  return JSON.stringify({
    format: "gmailpisu-backup-encrypted",
    version: 1,
    created_at: now,
    kdf: { name: "PBKDF2-HMAC-SHA256", iterations: ITERATIONS, salt: salt.toString("base64") },
    cipher: {
      name: "AES-256-GCM",
      nonce: nonce.toString("base64"),
      ciphertext: ciphertext.toString("base64"),
    },
  }, null, 2);
}

function importBackup(text, password) {
  const root = JSON.parse(text);
  if (root.format !== "gmailpisu-backup-encrypted" || root.version !== 1)
    throw new Error("format luar tidak dikenal");
  if (root.kdf.name !== "PBKDF2-HMAC-SHA256" || root.cipher.name !== "AES-256-GCM")
    throw new Error("metode enkripsi tidak dikenal");
  const salt = Buffer.from(root.kdf.salt, "base64");
  const nonce = Buffer.from(root.cipher.nonce, "base64");
  const combined = Buffer.from(root.cipher.ciphertext, "base64");
  if (salt.length !== 16 || nonce.length !== 12 || combined.length <= 16)
    throw new Error("ukuran salt/nonce/ciphertext salah");
  const key = crypto.pbkdf2Sync(password, salt, root.kdf.iterations, 32, "sha256");
  const decipher = crypto.createDecipheriv("aes-256-gcm", key, nonce);
  decipher.setAuthTag(combined.subarray(combined.length - 16));
  const plain = Buffer.concat([
    decipher.update(combined.subarray(0, combined.length - 16)),
    decipher.final(),
  ]);
  const inner = JSON.parse(plain.toString("utf8"));
  if (inner.format !== "gmailpisu-backup") throw new Error("isi backup tidak dikenal");
  if (inner.version === 1) throw new Error("backup versi lama (OAuth) ditolak");
  if (inner.version !== 2) throw new Error("versi isi backup tidak didukung");
  return inner;
}

// Deteksi OTP: cerminan persis logika Android (Otp.kt) dan desktop.
function detectOtp(subject, body) {
  const text = (subject + "\n" + body).slice(0, 20000);
  if (!text.trim()) return null;
  const keywordRanges = [...text.matchAll(/\b(kode|otp|verifikasi|verification|code|pin)\b/gi)]
    .map((m) => [m.index, m.index + m[0].length - 1]);
  const nearKeyword = (start, end) => keywordRanges.some(([ks, ke]) => {
    const gap = start > ke ? start - ke - 1 : ks > end ? ks - end - 1 : 0;
    return gap <= 40;
  });
  if (keywordRanges.length > 0) {
    for (const m of text.matchAll(/(?<!\d)(\d{3})[\s-](\d{3})(?!\d)/g)) {
      if (nearKeyword(m.index, m.index + m[0].length - 1)) return m[1] + m[2];
    }
    for (const m of text.matchAll(/(?<!\d)(\d{4,6})(?!\d)/g)) {
      if (nearKeyword(m.index, m.index + m[0].length - 1)) return m[1];
    }
  }
  const six = text.match(/(?<!\d)(\d{6})(?!\d)/);
  return six ? six[1] : null;
}

let passed = 0, failed = 0;
function check(name, cond) {
  if (cond) { passed++; console.log("PASS " + name); }
  else { failed++; console.log("FAIL " + name); }
}

function selfTest() {
  // OTP
  check("otp keyword 6 digit", detectOtp("Kode verifikasi", "Kode kamu 123456 ya") === "123456");
  check("otp keyword 4 digit", detectOtp("", "Your verification code is 4321") === "4321");
  check("otp berkelompok spasi", detectOtp("", "kode otp: 123 456") === "123456");
  check("otp berkelompok strip", detectOtp("", "PIN kamu 987-654") === "987654");
  check("otp 6 digit tanpa keyword", detectOtp("Halo", "angka 654321 di sini") === "654321");
  check("tahun tidak diambil", detectOtp("Laporan 2026", "terbit tahun 2026") === null);
  check("nomor panjang tidak diambil sebagian",
    detectOtp("kode", "hubungi 081234567890 untuk kode") === null);
  check("4 digit tanpa keyword tidak diambil", detectOtp("Halo", "harga 5000 rupiah") === null);
  check("keyword jauh tidak diambil",
    detectOtp("", "kode " + "x".repeat(60) + " 1234") === null);

  // Backup roundtrip
  const accounts = [{
    id: "uji1", email: "uji@example.com", name: "Uji",
    app_password: "abcdefghijklmnop", sort_order: 0,
    color: "#7FB6E8", signature: "",
  }];
  const json = exportBackup(accounts, "password-uji-123");
  check("app password tidak bocor plaintext", !json.includes("abcdefghijklmnop"));
  check("email tidak bocor plaintext", !json.includes("uji@example.com"));
  const inner = importBackup(json, "password-uji-123");
  check("roundtrip 1 akun", inner.accounts.length === 1);
  check("roundtrip app password utuh", inner.accounts[0].app_password === "abcdefghijklmnop");
  let wrongThrew = false;
  try { importBackup(json, "password-salah"); } catch { wrongThrew = true; }
  check("password salah ditolak", wrongThrew);
}

const [cmd, file, password] = process.argv.slice(2);
if (cmd === "import") {
  const inner = importBackup(fs.readFileSync(file, "utf8"), password);
  console.log(`IMPORT OK: ${inner.accounts.length} akun: ` +
    inner.accounts.map((a) => a.email).join(", "));
} else if (cmd === "export") {
  const accounts = [{
    id: "dari-node", email: "dari-node@example.com", name: "Dari Node",
    app_password: "ponmlkjihgfedcba", sort_order: 0,
    color: "#7FB6E8", signature: "Salam",
  }];
  fs.writeFileSync(file, exportBackup(accounts, password));
  console.log("EXPORT OK: " + file);
} else {
  selfTest();
  console.log(`\nHasil: ${passed} PASS, ${failed} FAIL`);
  process.exit(failed === 0 ? 0 : 1);
}
