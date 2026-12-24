import test from "node:test";
import assert from "node:assert/strict";

import {
  base64UrlEncode,
  decryptClaimPayload,
  encryptClaimPayload,
  handleRequest,
  isValidClaimChallenge,
  sha256Base64Url,
  timingSafeEqual,
  validateReturnUri,
} from "../src/index.js";

class MemoryKv {
  constructor() {
    this.map = new Map();
    this.ttls = new Map();
  }

  async get(key) {
    return this.map.get(key) ?? null;
  }

  async put(key, value, options = {}) {
    this.map.set(key, value);
    this.ttls.set(key, options.expirationTtl);
  }

  async delete(key) {
    this.map.delete(key);
  }
}

function makeEnv(overrides = {}) {
  return {
    GOOGLE_CLIENT_ID: "client-id-test.apps.googleusercontent.com",
    GOOGLE_CLIENT_SECRET: "client-secret-test-bukan-asli",
    PUBLIC_BASE_URL: "https://gmailpisu-auth.example.workers.dev",
    CLAIM_ENCRYPTION_KEY: base64UrlEncode(new Uint8Array(32).fill(7)),
    OAUTH_KV: new MemoryKv(),
    ...overrides,
  };
}

function jsonRequest(path, body) {
  return new Request(`https://gmailpisu-auth.example.workers.dev${path}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

test("validateReturnUri hanya menerima Android dan desktop loopback yang tepat", () => {
  assert.equal(validateReturnUri("android", "gmailpisu://oauth"), true);
  assert.equal(validateReturnUri("android", "gmailpisu://oauth?next=https://evil.example"), false);
  assert.equal(validateReturnUri("android", "https://evil.example/oauth"), false);

  assert.equal(validateReturnUri("desktop", "http://127.0.0.1:49152/oauth"), true);
  assert.equal(validateReturnUri("desktop", "http://localhost:49152/oauth"), false);
  assert.equal(validateReturnUri("desktop", "http://127.0.0.1:49152/oauth?x=1"), false);
  assert.equal(validateReturnUri("desktop", "http://127.0.0.1:80/oauth"), false);
  assert.equal(validateReturnUri("desktop", "https://127.0.0.1:49152/oauth"), false);
});

test("claim challenge adalah SHA-256 base64url 32 byte", async () => {
  const challenge = await sha256Base64Url("claim-secret-yang-cukup-panjang-123456");
  assert.equal(challenge.length, 43);
  assert.equal(isValidClaimChallenge(challenge), true);
  assert.equal(isValidClaimChallenge("terlalu-pendek"), false);
  assert.equal(timingSafeEqual(challenge, challenge), true);
  assert.equal(timingSafeEqual(challenge, `${challenge.slice(0, -1)}A`), false);
});

test("payload claim terenkripsi AES-GCM dan dapat dibuka kembali", async () => {
  const env = makeEnv();
  const payload = { email: "user@example.com", refresh_token: "refresh-token-test" };
  const stored = await encryptClaimPayload(env, "claim-code-test", payload);

  assert.equal(stored.encrypted, true);
  assert.equal(JSON.stringify(stored).includes("refresh-token-test"), false);
  assert.deepEqual(
    await decryptClaimPayload(env, "claim-code-test", stored),
    payload,
  );
});

test("GET /health sesuai kontrak dan no-store", async () => {
  const response = await handleRequest(
    new Request("https://gmailpisu-auth.example.workers.dev/health"),
    makeEnv(),
  );

  assert.equal(response.status, 200);
  assert.equal(response.headers.get("cache-control"), "no-store");
  assert.deepEqual(await response.json(), {
    ok: true,
    service: "gmailpisu-auth",
    version: "0.1.0",
  });
});

test("alur start -> callback -> claim sekali pakai dengan Google mock", async () => {
  const env = makeEnv();
  const claimSecret = "claim-secret-aplikasi-yang-panjang-123456789";
  const claimChallenge = await sha256Base64Url(claimSecret);

  const startUrl = new URL("https://gmailpisu-auth.example.workers.dev/oauth/start");
  startUrl.searchParams.set("platform", "desktop");
  startUrl.searchParams.set("return_uri", "http://127.0.0.1:49152/oauth");
  startUrl.searchParams.set("claim_challenge", claimChallenge);

  const startResponse = await handleRequest(new Request(startUrl), env);
  assert.equal(startResponse.status, 302);
  assert.equal(startResponse.headers.get("cache-control"), "no-store");

  const googleUrl = new URL(startResponse.headers.get("location"));
  assert.equal(googleUrl.origin, "https://accounts.google.com");
  assert.equal(googleUrl.searchParams.get("access_type"), "offline");
  assert.equal(googleUrl.searchParams.get("prompt"), "consent");
  assert.equal(googleUrl.searchParams.get("code_challenge_method"), "S256");
  assert.ok(googleUrl.searchParams.get("code_challenge"));

  const state = googleUrl.searchParams.get("state");
  assert.ok(state);
  assert.equal(env.OAUTH_KV.ttls.get(`state:${state}`), 600);

  const fetchMock = async (url, init = {}) => {
    const target = String(url);
    if (target === "https://oauth2.googleapis.com/token") {
      const body = new URLSearchParams(init.body);
      assert.equal(body.get("grant_type"), "authorization_code");
      assert.ok(body.get("code_verifier"));
      return Response.json({
        access_token: "access-token-test",
        refresh_token: "refresh-token-test-panjang",
        expires_in: 3600,
        scope: "openid email profile https://www.googleapis.com/auth/gmail.modify",
        token_type: "Bearer",
      });
    }
    if (target === "https://openidconnect.googleapis.com/v1/userinfo") {
      return Response.json({
        email: "user@example.com",
        name: "Pengguna Test",
        picture: "https://example.com/foto.jpg",
      });
    }
    if (target === "https://gmail.googleapis.com/gmail/v1/users/me/profile") {
      return Response.json({ emailAddress: "user@example.com" });
    }
    throw new Error(`URL mock tidak dikenal: ${target}`);
  };

  const callbackResponse = await handleRequest(
    new Request(
      `https://gmailpisu-auth.example.workers.dev/oauth/callback?code=code-test&state=${encodeURIComponent(state)}`,
    ),
    env,
    fetchMock,
  );
  assert.equal(callbackResponse.status, 302);

  const returnUrl = new URL(callbackResponse.headers.get("location"));
  assert.equal(returnUrl.origin, "http://127.0.0.1:49152");
  const claimCode = returnUrl.searchParams.get("claim_code");
  assert.ok(claimCode);
  assert.equal(env.OAUTH_KV.ttls.get(`claim:${claimCode}`), 300);

  // Isi KV tidak boleh memperlihatkan refresh token plaintext.
  const storedClaim = await env.OAUTH_KV.get(`claim:${claimCode}`);
  assert.equal(storedClaim.includes("refresh-token-test-panjang"), false);

  const claimResponse = await handleRequest(
    jsonRequest("/oauth/claim", {
      claim_code: claimCode,
      claim_secret: claimSecret,
    }),
    env,
    fetchMock,
  );
  assert.equal(claimResponse.status, 200);
  const claimed = await claimResponse.json();
  assert.equal(claimed.email, "user@example.com");
  assert.equal(claimed.refresh_token, "refresh-token-test-panjang");

  const secondClaim = await handleRequest(
    jsonRequest("/oauth/claim", {
      claim_code: claimCode,
      claim_secret: claimSecret,
    }),
    env,
    fetchMock,
  );
  assert.equal(secondClaim.status, 404);
});

test("claim secret salah memusnahkan claim", async () => {
  const env = makeEnv();
  const claimSecret = "claim-secret-benar-yang-panjang-123456789";
  const claimCode = "claim-code-test-12345678901234567890";
  const stored = await encryptClaimPayload(env, claimCode, {
    email: "user@example.com",
    refresh_token: "refresh-token-test",
  });
  await env.OAUTH_KV.put(
    `claim:${claimCode}`,
    JSON.stringify({
      version: 1,
      claim_challenge: await sha256Base64Url(claimSecret),
      ...stored,
    }),
    { expirationTtl: 300 },
  );

  const response = await handleRequest(
    jsonRequest("/oauth/claim", {
      claim_code: claimCode,
      claim_secret: "claim-secret-salah-yang-panjang-123456789",
    }),
    env,
  );
  assert.equal(response.status, 403);
  assert.equal(await env.OAUTH_KV.get(`claim:${claimCode}`), null);
});

test("refresh sukses dan invalid_grant diteruskan sebagai error aman", async () => {
  const env = makeEnv();

  const okFetch = async () =>
    Response.json({
      access_token: "access-token-baru",
      expires_in: 3599,
      scope: "openid email profile https://www.googleapis.com/auth/gmail.modify",
      token_type: "Bearer",
    });
  const ok = await handleRequest(
    jsonRequest("/oauth/refresh", { refresh_token: "refresh-token-test" }),
    env,
    okFetch,
  );
  assert.equal(ok.status, 200);
  assert.equal((await ok.json()).access_token, "access-token-baru");

  const invalidFetch = async () =>
    Response.json(
      { error: "invalid_grant", error_description: "detail internal google" },
      { status: 400 },
    );
  const invalid = await handleRequest(
    jsonRequest("/oauth/refresh", { refresh_token: "refresh-token-test" }),
    env,
    invalidFetch,
  );
  assert.equal(invalid.status, 401);
  const body = await invalid.json();
  assert.equal(body.error, "invalid_grant");
  assert.equal(JSON.stringify(body).includes("detail internal google"), false);
  assert.equal(JSON.stringify(body).includes("refresh-token-test"), false);
});

test("revoke idempoten dan method salah ditolak", async () => {
  const env = makeEnv();
  const revoke = await handleRequest(
    jsonRequest("/oauth/revoke", { refresh_token: "refresh-token-test" }),
    env,
    async () => new Response(null, { status: 400 }),
  );
  assert.equal(revoke.status, 200);
  assert.deepEqual(await revoke.json(), { ok: true });

  const wrongMethod = await handleRequest(
    new Request("https://gmailpisu-auth.example.workers.dev/oauth/refresh"),
    env,
  );
  assert.equal(wrongMethod.status, 405);
  assert.equal(wrongMethod.headers.get("access-control-allow-origin"), null);
});
