// Gmailpisu Auth backend — Cloudflare Worker.
//
// Keamanan penting:
// - Worker ini TIDAK menyimpan email, password, isi mailbox, atau refresh token permanen.
// - Refresh token hanya singgah sebentar di memori saat callback/refresh/revoke.
// - Payload claim berumur pendek di KV dan dihapus setelah sekali diambil.
// - Jangan menambahkan console.log untuk body, token, claim code, atau claim secret.

export const VERSION = "0.1.0";
export const SCOPES =
  "openid email profile https://www.googleapis.com/auth/gmail.modify";

const GOOGLE_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth";
const GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token";
const GOOGLE_REVOKE_URL = "https://oauth2.googleapis.com/revoke";
const GOOGLE_USERINFO_URL = "https://openidconnect.googleapis.com/v1/userinfo";
const GMAIL_PROFILE_URL =
  "https://gmail.googleapis.com/gmail/v1/users/me/profile";

const STATE_TTL_SECONDS = 10 * 60;
const CLAIM_TTL_SECONDS = 5 * 60;
const MAX_JSON_BODY_BYTES = 16 * 1024;

const SECURITY_HEADERS = {
  "Cache-Control": "no-store",
  "X-Content-Type-Options": "nosniff",
  "Referrer-Policy": "no-referrer",
  "Content-Security-Policy": "default-src 'none'; frame-ancestors 'none'",
};

const textEncoder = new TextEncoder();
const textDecoder = new TextDecoder();

export function base64UrlEncode(bytes) {
  const view = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  let binary = "";
  for (const byte of view) binary += String.fromCharCode(byte);
  return btoa(binary)
    .replaceAll("+", "-")
    .replaceAll("/", "_")
    .replaceAll("=", "");
}

export function base64UrlDecode(value) {
  if (typeof value !== "string" || !/^[A-Za-z0-9_-]+$/.test(value)) {
    throw new Error("invalid_base64url");
  }
  const padded = value
    .replaceAll("-", "+")
    .replaceAll("_", "/")
    .padEnd(Math.ceil(value.length / 4) * 4, "=");
  const binary = atob(padded);
  return Uint8Array.from(binary, (char) => char.charCodeAt(0));
}

export function randomToken(byteLength = 32) {
  const bytes = new Uint8Array(byteLength);
  crypto.getRandomValues(bytes);
  return base64UrlEncode(bytes);
}

export async function sha256Base64Url(value) {
  const digest = await crypto.subtle.digest(
    "SHA-256",
    textEncoder.encode(String(value)),
  );
  return base64UrlEncode(new Uint8Array(digest));
}

export function timingSafeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string") return false;
  const left = textEncoder.encode(a);
  const right = textEncoder.encode(b);
  let diff = left.length ^ right.length;
  const length = Math.max(left.length, right.length);
  for (let i = 0; i < length; i += 1) {
    diff |= (left[i] ?? 0) ^ (right[i] ?? 0);
  }
  return diff === 0;
}

export function isValidClaimChallenge(value) {
  if (typeof value !== "string" || !/^[A-Za-z0-9_-]{43}$/.test(value)) {
    return false;
  }
  try {
    return base64UrlDecode(value).length === 32;
  } catch {
    return false;
  }
}

export function isValidClaimSecret(value) {
  return (
    typeof value === "string" &&
    value.length >= 32 &&
    value.length <= 512 &&
    !/\s/.test(value)
  );
}

export function isValidRefreshToken(value) {
  return (
    typeof value === "string" &&
    value.length >= 10 &&
    value.length <= 4096 &&
    !/\s/.test(value)
  );
}

/**
 * Validasi return_uri sangat ketat untuk mencegah open redirect.
 * Android: gmailpisu://oauth
 * Desktop: http://127.0.0.1:<port>/oauth
 */
export function validateReturnUri(platform, returnUri) {
  if (typeof returnUri !== "string" || returnUri.length > 512) return false;

  let url;
  try {
    url = new URL(returnUri);
  } catch {
    return false;
  }

  if (url.username || url.password || url.search || url.hash) return false;

  if (platform === "android") {
    return (
      url.protocol === "gmailpisu:" &&
      url.hostname === "oauth" &&
      url.port === "" &&
      (url.pathname === "" || url.pathname === "/")
    );
  }

  if (platform === "desktop") {
    if (
      url.protocol !== "http:" ||
      url.hostname !== "127.0.0.1" ||
      url.pathname !== "/oauth" ||
      !url.port
    ) {
      return false;
    }
    const port = Number(url.port);
    return Number.isInteger(port) && port >= 1024 && port <= 65535;
  }

  return false;
}

export function normalizePublicBaseUrl(env, request) {
  const configured = typeof env?.PUBLIC_BASE_URL === "string"
    ? env.PUBLIC_BASE_URL.trim()
    : "";
  const raw = configured || new URL(request.url).origin;

  let url;
  try {
    url = new URL(raw);
  } catch {
    return null;
  }

  const isLocalhost =
    url.hostname === "localhost" || url.hostname === "127.0.0.1";
  if (url.protocol !== "https:" && !(isLocalhost && url.protocol === "http:")) {
    return null;
  }
  if (url.username || url.password || url.search || url.hash) return null;

  // PUBLIC_BASE_URL harus origin saja, misalnya
  // https://gmailpisu-auth.nama.workers.dev
  if (url.pathname !== "/" && url.pathname !== "") return null;
  return url.origin;
}

function jsonResponse(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...SECURITY_HEADERS,
      "Content-Type": "application/json; charset=utf-8",
    },
  });
}

function errorResponse(status, code, message) {
  return jsonResponse({ error: code, message }, status);
}

function redirectResponse(location) {
  return new Response(null, {
    status: 302,
    headers: {
      ...SECURITY_HEADERS,
      Location: location,
    },
  });
}

function redirectWithParams(returnUri, params) {
  const url = new URL(returnUri);
  for (const [key, value] of Object.entries(params)) {
    url.searchParams.set(key, value);
  }
  return redirectResponse(url.toString());
}

function hasBaseConfig(env) {
  return Boolean(
    env &&
      typeof env.GOOGLE_CLIENT_ID === "string" &&
      env.GOOGLE_CLIENT_ID.trim() &&
      typeof env.GOOGLE_CLIENT_SECRET === "string" &&
      env.GOOGLE_CLIENT_SECRET.trim() &&
      env.OAUTH_KV &&
      typeof env.OAUTH_KV.get === "function" &&
      typeof env.OAUTH_KV.put === "function" &&
      typeof env.OAUTH_KV.delete === "function",
  );
}

async function readJsonBody(request) {
  const contentType = request.headers.get("content-type") || "";
  if (!contentType.toLowerCase().includes("application/json")) {
    return { error: errorResponse(415, "invalid_content_type", "Body harus JSON.") };
  }

  const text = await request.text();
  if (textEncoder.encode(text).length > MAX_JSON_BODY_BYTES) {
    return { error: errorResponse(413, "body_too_large", "Body terlalu besar.") };
  }

  try {
    const value = JSON.parse(text);
    if (!value || typeof value !== "object" || Array.isArray(value)) {
      return { error: errorResponse(400, "invalid_json", "JSON tidak valid.") };
    }
    return { value };
  } catch {
    return { error: errorResponse(400, "invalid_json", "JSON tidak valid.") };
  }
}

async function importClaimKey(env) {
  const raw = env?.CLAIM_ENCRYPTION_KEY;
  if (raw === undefined || raw === null || raw === "") return null;
  if (typeof raw !== "string") throw new Error("invalid_claim_key");

  let keyBytes;
  try {
    // Terima base64url maupun base64 biasa, tepat 32 byte untuk AES-256.
    keyBytes = base64UrlDecode(raw.trim().replaceAll("+", "-").replaceAll("/", "_").replaceAll("=", ""));
  } catch {
    throw new Error("invalid_claim_key");
  }
  if (keyBytes.length !== 32) throw new Error("invalid_claim_key");

  return crypto.subtle.importKey("raw", keyBytes, { name: "AES-GCM" }, false, [
    "encrypt",
    "decrypt",
  ]);
}

export async function encryptClaimPayload(env, claimCode, payload) {
  const key = await importClaimKey(env);
  if (!key) return { encrypted: false, data: payload };

  const iv = new Uint8Array(12);
  crypto.getRandomValues(iv);
  const ciphertext = await crypto.subtle.encrypt(
    {
      name: "AES-GCM",
      iv,
      additionalData: textEncoder.encode(`gmailpisu-claim:${claimCode}`),
    },
    key,
    textEncoder.encode(JSON.stringify(payload)),
  );

  return {
    encrypted: true,
    iv: base64UrlEncode(iv),
    data: base64UrlEncode(new Uint8Array(ciphertext)),
  };
}

export async function decryptClaimPayload(env, claimCode, record) {
  if (!record?.encrypted) return record?.data;

  const key = await importClaimKey(env);
  if (!key) throw new Error("claim_key_missing");

  const plaintext = await crypto.subtle.decrypt(
    {
      name: "AES-GCM",
      iv: base64UrlDecode(record.iv),
      additionalData: textEncoder.encode(`gmailpisu-claim:${claimCode}`),
    },
    key,
    base64UrlDecode(record.data),
  );
  return JSON.parse(textDecoder.decode(plaintext));
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function kvGetWithRetry(kv, key) {
  // KV Cloudflare bersifat eventually consistent. Claim biasanya diambil
  // segera setelah callback, jadi beri kesempatan propagasi singkat.
  const delays = [0, 250, 500, 1000, 2000];
  for (const delay of delays) {
    if (delay) await sleep(delay);
    const value = await kv.get(key);
    if (value !== null && value !== undefined) return value;
  }
  return null;
}

async function fetchJson(fetchImpl, url, init) {
  const response = await fetchImpl(url, init);
  let body = null;
  try {
    body = await response.json();
  } catch {
    body = null;
  }
  return { response, body };
}

function safeGoogleErrorCode(body) {
  const code = body?.error;
  if (typeof code === "string" && /^[a-z0-9_.-]{1,64}$/i.test(code)) {
    return code;
  }
  return "google_error";
}

async function handleStart(request, env) {
  if (!hasBaseConfig(env)) {
    return errorResponse(503, "server_not_configured", "Backend belum dikonfigurasi.");
  }

  const url = new URL(request.url);
  const platform = url.searchParams.get("platform");
  const returnUri = url.searchParams.get("return_uri");
  const claimChallenge = url.searchParams.get("claim_challenge");

  if (platform !== "android" && platform !== "desktop") {
    return errorResponse(400, "invalid_platform", "Platform tidak valid.");
  }
  if (!validateReturnUri(platform, returnUri)) {
    return errorResponse(400, "invalid_return_uri", "Return URI tidak diizinkan.");
  }
  if (!isValidClaimChallenge(claimChallenge)) {
    return errorResponse(400, "invalid_claim_challenge", "Claim challenge tidak valid.");
  }

  const publicBaseUrl = normalizePublicBaseUrl(env, request);
  if (!publicBaseUrl) {
    return errorResponse(503, "server_not_configured", "PUBLIC_BASE_URL tidak valid.");
  }

  const state = randomToken(32);
  const codeVerifier = randomToken(48); // 64 karakter, sesuai PKCE.
  const codeChallenge = await sha256Base64Url(codeVerifier);

  await env.OAUTH_KV.put(
    `state:${state}`,
    JSON.stringify({
      platform,
      return_uri: returnUri,
      claim_challenge: claimChallenge,
      code_verifier: codeVerifier,
      created_at: new Date().toISOString(),
    }),
    { expirationTtl: STATE_TTL_SECONDS },
  );

  const googleUrl = new URL(GOOGLE_AUTH_URL);
  googleUrl.searchParams.set("client_id", env.GOOGLE_CLIENT_ID.trim());
  googleUrl.searchParams.set("redirect_uri", `${publicBaseUrl}/oauth/callback`);
  googleUrl.searchParams.set("response_type", "code");
  googleUrl.searchParams.set("scope", SCOPES);
  googleUrl.searchParams.set("access_type", "offline");
  googleUrl.searchParams.set("prompt", "consent");
  googleUrl.searchParams.set("include_granted_scopes", "true");
  googleUrl.searchParams.set("state", state);
  googleUrl.searchParams.set("code_challenge", codeChallenge);
  googleUrl.searchParams.set("code_challenge_method", "S256");

  return redirectResponse(googleUrl.toString());
}

async function handleCallback(request, env, fetchImpl) {
  if (!hasBaseConfig(env)) {
    return errorResponse(503, "server_not_configured", "Backend belum dikonfigurasi.");
  }

  const url = new URL(request.url);
  const state = url.searchParams.get("state");
  const code = url.searchParams.get("code");
  const googleError = url.searchParams.get("error");

  if (!state || state.length > 256) {
    return errorResponse(400, "invalid_state", "State tidak valid atau sudah kedaluwarsa.");
  }

  const stateKey = `state:${state}`;
  const rawState = await kvGetWithRetry(env.OAUTH_KV, stateKey);
  // State sekali pakai: hapus sebelum proses lanjutan apa pun.
  await env.OAUTH_KV.delete(stateKey);

  if (!rawState) {
    return errorResponse(400, "invalid_state", "State tidak valid atau sudah kedaluwarsa.");
  }

  let saved;
  try {
    saved = JSON.parse(rawState);
  } catch {
    return errorResponse(400, "invalid_state", "State tidak valid atau sudah kedaluwarsa.");
  }

  if (!validateReturnUri(saved.platform, saved.return_uri)) {
    return errorResponse(400, "invalid_state", "State tidak valid atau sudah kedaluwarsa.");
  }

  if (googleError) {
    const safeError = googleError === "access_denied" ? "access_denied" : "oauth_error";
    return redirectWithParams(saved.return_uri, { error: safeError });
  }
  if (!code || code.length > 4096) {
    return redirectWithParams(saved.return_uri, { error: "missing_code" });
  }

  const publicBaseUrl = normalizePublicBaseUrl(env, request);
  if (!publicBaseUrl) {
    return redirectWithParams(saved.return_uri, { error: "server_not_configured" });
  }

  let tokenResult;
  try {
    tokenResult = await fetchJson(fetchImpl, GOOGLE_TOKEN_URL, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({
        code,
        client_id: env.GOOGLE_CLIENT_ID.trim(),
        client_secret: env.GOOGLE_CLIENT_SECRET.trim(),
        redirect_uri: `${publicBaseUrl}/oauth/callback`,
        grant_type: "authorization_code",
        code_verifier: saved.code_verifier,
      }),
    });
  } catch {
    return redirectWithParams(saved.return_uri, { error: "token_exchange_failed" });
  }

  if (!tokenResult.response.ok || !tokenResult.body?.access_token) {
    return redirectWithParams(saved.return_uri, { error: "token_exchange_failed" });
  }

  const refreshToken = tokenResult.body.refresh_token;
  if (!isValidRefreshToken(refreshToken)) {
    // Jangan simpan akun setengah jadi. Aplikasi harus meminta hubungkan ulang.
    return redirectWithParams(saved.return_uri, { error: "no_refresh_token" });
  }

  const grantedScopes =
    typeof tokenResult.body.scope === "string" ? tokenResult.body.scope.split(/\s+/) : [];
  if (
    grantedScopes.length > 0 &&
    !grantedScopes.includes("https://www.googleapis.com/auth/gmail.modify")
  ) {
    return redirectWithParams(saved.return_uri, { error: "insufficient_scope" });
  }

  const accessToken = tokenResult.body.access_token;
  const [userinfoResult, gmailProfileResult] = await Promise.allSettled([
    fetchJson(fetchImpl, GOOGLE_USERINFO_URL, {
      headers: { Authorization: `Bearer ${accessToken}` },
    }),
    fetchJson(fetchImpl, GMAIL_PROFILE_URL, {
      headers: { Authorization: `Bearer ${accessToken}` },
    }),
  ]);
  const userinfo =
    userinfoResult.status === "fulfilled" && userinfoResult.value.response.ok
      ? userinfoResult.value.body
      : null;
  const gmailProfile =
    gmailProfileResult.status === "fulfilled" && gmailProfileResult.value.response.ok
      ? gmailProfileResult.value.body
      : null;

  const email = userinfo?.email || gmailProfile?.emailAddress;
  if (typeof email !== "string" || !email.includes("@")) {
    return redirectWithParams(saved.return_uri, { error: "profile_failed" });
  }

  const payload = {
    email,
    name: typeof userinfo?.name === "string" ? userinfo.name : "",
    picture: typeof userinfo?.picture === "string" ? userinfo.picture : "",
    refresh_token: refreshToken,
    scope:
      typeof tokenResult.body.scope === "string" && tokenResult.body.scope
        ? tokenResult.body.scope
        : SCOPES,
    connected_at: new Date().toISOString(),
  };

  const claimCode = randomToken(32);
  let storedPayload;
  try {
    storedPayload = await encryptClaimPayload(env, claimCode, payload);
  } catch {
    // Jika CLAIM_ENCRYPTION_KEY tersedia tetapi salah, gagal tertutup.
    // Jangan diam-diam menyimpan plaintext.
    return redirectWithParams(saved.return_uri, { error: "server_not_configured" });
  }

  await env.OAUTH_KV.put(
    `claim:${claimCode}`,
    JSON.stringify({
      version: 1,
      claim_challenge: saved.claim_challenge,
      created_at: payload.connected_at,
      ...storedPayload,
    }),
    { expirationTtl: CLAIM_TTL_SECONDS },
  );

  return redirectWithParams(saved.return_uri, { claim_code: claimCode });
}

async function handleClaim(request, env) {
  if (!hasBaseConfig(env)) {
    return errorResponse(503, "server_not_configured", "Backend belum dikonfigurasi.");
  }

  const parsed = await readJsonBody(request);
  if (parsed.error) return parsed.error;

  const { claim_code: claimCode, claim_secret: claimSecret } = parsed.value;
  if (
    typeof claimCode !== "string" ||
    !/^[A-Za-z0-9_-]{32,128}$/.test(claimCode) ||
    !isValidClaimSecret(claimSecret)
  ) {
    return errorResponse(400, "invalid_claim", "Claim tidak valid atau sudah kedaluwarsa.");
  }

  const claimKey = `claim:${claimCode}`;
  const rawClaim = await kvGetWithRetry(env.OAUTH_KV, claimKey);
  if (!rawClaim) {
    return errorResponse(404, "claim_not_found", "Claim tidak valid atau sudah kedaluwarsa.");
  }

  let record;
  try {
    record = JSON.parse(rawClaim);
  } catch {
    await env.OAUTH_KV.delete(claimKey);
    return errorResponse(404, "claim_not_found", "Claim tidak valid atau sudah kedaluwarsa.");
  }

  const actualChallenge = await sha256Base64Url(claimSecret);
  if (!timingSafeEqual(actualChallenge, record.claim_challenge)) {
    // Claim secret dibuat aplikasi, bukan diketik pengguna. Salah berarti
    // percobaan tidak sah, jadi claim langsung dimusnahkan.
    await env.OAUTH_KV.delete(claimKey);
    return errorResponse(403, "invalid_claim_secret", "Claim tidak valid atau sudah kedaluwarsa.");
  }

  // Sekali pakai: hapus sebelum payload dikembalikan.
  await env.OAUTH_KV.delete(claimKey);

  let payload;
  try {
    payload = await decryptClaimPayload(env, claimCode, record);
  } catch {
    return errorResponse(500, "claim_decrypt_failed", "Claim tidak dapat dibuka. Hubungkan ulang akun.");
  }

  if (!payload || !isValidRefreshToken(payload.refresh_token) || !payload.email) {
    return errorResponse(500, "claim_invalid", "Claim tidak dapat dibuka. Hubungkan ulang akun.");
  }

  return jsonResponse({
    email: payload.email,
    name: payload.name || "",
    picture: payload.picture || "",
    refresh_token: payload.refresh_token,
    scope: payload.scope || SCOPES,
    connected_at: payload.connected_at || new Date().toISOString(),
  });
}

async function handleRefresh(request, env, fetchImpl) {
  if (!hasBaseConfig(env)) {
    return errorResponse(503, "server_not_configured", "Backend belum dikonfigurasi.");
  }

  const parsed = await readJsonBody(request);
  if (parsed.error) return parsed.error;

  const refreshToken = parsed.value.refresh_token;
  if (!isValidRefreshToken(refreshToken)) {
    return errorResponse(400, "invalid_refresh_token", "Refresh token tidak valid.");
  }

  let result;
  try {
    result = await fetchJson(fetchImpl, GOOGLE_TOKEN_URL, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({
        client_id: env.GOOGLE_CLIENT_ID.trim(),
        client_secret: env.GOOGLE_CLIENT_SECRET.trim(),
        refresh_token: refreshToken,
        grant_type: "refresh_token",
      }),
    });
  } catch {
    return errorResponse(502, "google_unavailable", "Google tidak dapat dihubungi. Coba lagi.");
  }

  if (!result.response.ok || !result.body?.access_token) {
    const googleCode = safeGoogleErrorCode(result.body);
    if (googleCode === "invalid_grant") {
      return errorResponse(
        401,
        "invalid_grant",
        "Token sudah kedaluwarsa atau dicabut. Hubungkan ulang akun.",
      );
    }
    if (googleCode === "invalid_client" || googleCode === "unauthorized_client") {
      return errorResponse(503, "server_not_configured", "Backend belum dikonfigurasi dengan benar.");
    }
    return errorResponse(502, googleCode, "Google menolak permintaan token.");
  }

  return jsonResponse({
    access_token: result.body.access_token,
    expires_in: Number(result.body.expires_in) || 3600,
    scope: typeof result.body.scope === "string" ? result.body.scope : SCOPES,
    token_type: typeof result.body.token_type === "string" ? result.body.token_type : "Bearer",
  });
}

async function handleRevoke(request, env, fetchImpl) {
  if (!hasBaseConfig(env)) {
    return errorResponse(503, "server_not_configured", "Backend belum dikonfigurasi.");
  }

  const parsed = await readJsonBody(request);
  if (parsed.error) return parsed.error;

  const refreshToken = parsed.value.refresh_token;
  if (!isValidRefreshToken(refreshToken)) {
    return errorResponse(400, "invalid_refresh_token", "Refresh token tidak valid.");
  }

  let response;
  try {
    response = await fetchImpl(GOOGLE_REVOKE_URL, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ token: refreshToken }),
    });
  } catch {
    return errorResponse(502, "google_unavailable", "Google tidak dapat dihubungi. Coba lagi.");
  }

  // Token yang sudah tidak berlaku dianggap selesai dicabut (idempoten).
  if (response.ok || response.status === 400) {
    return jsonResponse({ ok: true });
  }
  return errorResponse(502, "google_revoke_failed", "Google gagal mencabut token. Coba lagi.");
}

export async function handleRequest(request, env, fetchImpl = globalThis.fetch) {
  const url = new URL(request.url);
  const path = url.pathname;

  try {
    if (path === "/health") {
      if (request.method !== "GET") {
        return errorResponse(405, "method_not_allowed", "Method tidak diizinkan.");
      }
      return jsonResponse({ ok: true, service: "gmailpisu-auth", version: VERSION });
    }

    if (path === "/oauth/start") {
      if (request.method !== "GET") {
        return errorResponse(405, "method_not_allowed", "Method tidak diizinkan.");
      }
      return await handleStart(request, env);
    }

    if (path === "/oauth/callback") {
      if (request.method !== "GET") {
        return errorResponse(405, "method_not_allowed", "Method tidak diizinkan.");
      }
      return await handleCallback(request, env, fetchImpl);
    }

    if (path === "/oauth/claim") {
      if (request.method !== "POST") {
        return errorResponse(405, "method_not_allowed", "Method tidak diizinkan.");
      }
      return await handleClaim(request, env);
    }

    if (path === "/oauth/refresh") {
      if (request.method !== "POST") {
        return errorResponse(405, "method_not_allowed", "Method tidak diizinkan.");
      }
      return await handleRefresh(request, env, fetchImpl);
    }

    if (path === "/oauth/revoke") {
      if (request.method !== "POST") {
        return errorResponse(405, "method_not_allowed", "Method tidak diizinkan.");
      }
      return await handleRevoke(request, env, fetchImpl);
    }

    return errorResponse(404, "not_found", "Endpoint tidak ditemukan.");
  } catch {
    // Jangan bocorkan detail error internal.
    return errorResponse(500, "internal_error", "Terjadi kesalahan di backend.");
  }
}

export default {
  fetch(request, env) {
    return handleRequest(request, env);
  },
};
