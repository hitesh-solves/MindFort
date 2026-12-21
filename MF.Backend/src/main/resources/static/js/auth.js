// MindFort account/auth module.
//  - LOCAL mode (default): accounts live in this browser's localStorage. Passwords are never stored in
//    plain text (PBKDF2-SHA256 + random salt via WebCrypto). Works offline, but is NOT shared across
//    devices/browsers and cannot send verification emails.
//  - API mode (window.MINDFORT_API_BASE set): talks to a real backend (see README.md for the contract).
(() => {
  'use strict';
  const API = (window.MINDFORT_API_BASE || '').replace(/\/+$/, '');
  const USERS = 'mindfort.users', SESSION = 'mindfort.session', TOKEN = 'mindfort.token', USER = 'mindfort.user';
  const read = k => { try { return JSON.parse(localStorage.getItem(k)); } catch (e) { return null; } };
  const write = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) {} };
  const drop = k => { try { localStorage.removeItem(k); } catch (e) {} };
  const b64 = buf => btoa(String.fromCharCode(...new Uint8Array(buf)));
  const unb64 = s => Uint8Array.from(atob(s), c => c.charCodeAt(0));
  const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;
  const norm = e => String(e || '').trim().toLowerCase();

  function check(email, password) {
    if (!email) throw new Error('Enter your email address.');
    if (!EMAIL_RE.test(email)) throw new Error('Enter a valid email address.');
    if (!password) throw new Error('Enter a password.');
    if (String(password).length < 8) throw new Error('Password must be at least 8 characters.');
  }

  async function derive(password, salt) {
    if (!(window.crypto && crypto.subtle)) {
      throw new Error('Secure browser features are unavailable. Open MindFort via https:// or http://localhost.');
    }
    const key = await crypto.subtle.importKey('raw', new TextEncoder().encode(password), 'PBKDF2', false, ['deriveBits']);
    return b64(await crypto.subtle.deriveBits({ name: 'PBKDF2', salt, iterations: 150000, hash: 'SHA-256' }, key, 256));
  }

  let user = null;
  if (API) user = read(USER);
  else {
    const e = read(SESSION), u = read(USERS) || {};
    if (e && u[e]) user = { email: e, created: u[e].created };
  }

  async function call(path, method, body) {
    const headers = { 'Content-Type': 'application/json' };
    const t = read(TOKEN); if (t) headers.Authorization = 'Bearer ' + t;
    let res;
    try { res = await fetch(API + path, { method, headers, body: body ? JSON.stringify(body) : undefined }); }
    catch (e) { throw new Error('Cannot reach the Spring Boot server. Check that it is running and try again.'); }
    const ct = (res.headers.get('content-type') || '').toLowerCase();
    const text = await res.text();
    let data = null;
    if (text) {
      try { data = JSON.parse(text); } catch (e) { data = null; }
    }
    if (!res.ok) {
      const msg = (data && (data.error || data.message)) || ('Request failed (' + res.status + ').');
      const err = new Error(msg);
      err.status = res.status;
      if (res.status === 401 && !path.startsWith('/auth/')) {
        drop(TOKEN); drop(USER); drop('mindfort.v2'); user = null;
      }
      throw err;
    }
    if (text && (!data || (!ct.includes('application/json') && typeof data !== 'object'))) {
      throw new Error('Unexpected response from server. Ensure the Spring Boot backend is running.');
    }
    return data || {};
  }
  function adopt(d, email) {
    if (!d || (!d.token && !d.user)) {
      throw new Error('Invalid authentication response from server.');
    }
    if (d.token) write(TOKEN, d.token);
    user = d.user || { email };
    write(USER, user);
  }

  window.MFAuth = {
    mode: () => (API ? 'api' : 'local'),
    current: () => user,
    token: () => read(TOKEN),
    request: (path, method = 'GET', body) => call(path, method, body),

    async init() {
      if (!API || !read(TOKEN)) return user;
      try { user = await call('/auth/me', 'GET'); write(USER, user); }
      catch (e) { if (e.status === 401) { drop(TOKEN); drop(USER); user = null; } }
      return user;
    },

    async signup(email, password) {
      email = norm(email); check(email, password);
      if (API) {
        const d = await call('/auth/signup', 'POST', { email, password });
        adopt(d, email);
        return {
          verificationRequired: !!d.verificationRequired,
          otpSent: d.otpSent !== false,
          message: d.message || null,
          otpPolicy: d.otpPolicy || null,
          cooldownUntil: Number(d.cooldownUntil) || 0,
          email
        };
      }
      const users = read(USERS) || {};
      if (users[email]) throw new Error('An account with this email already exists.');
      const salt = crypto.getRandomValues(new Uint8Array(16));
      users[email] = { salt: b64(salt), hash: await derive(password, salt), created: new Date().toISOString() };
      write(USERS, users); write(SESSION, email);
      user = { email, created: users[email].created };
      return { verificationRequired: false };
    },

    async login(email, password) {
      email = norm(email);
      if (!email) throw new Error('Enter your email address.');
      if (!EMAIL_RE.test(email)) throw new Error('Enter a valid email address.');
      if (!password) throw new Error('Enter your password.');
      if (API) {
        const d = await call('/auth/login', 'POST', { email, password });
        adopt(d, email);
        return { verificationRequired: !!d.verificationRequired, otpPolicy: d.otpPolicy || null };
      }
      const rec = (read(USERS) || {})[email];
      const bad = new Error('Incorrect email or password.');
      if (!rec) throw bad;
      if (await derive(password, unb64(rec.salt)) !== rec.hash) throw bad;
      write(SESSION, email); user = { email, created: rec.created };
      return {};
    },

    async sendOtp() {
      if (!API) throw new Error('Email OTP verification requires server API mode.');
      return await call('/auth/send-otp', 'POST', {});
    },

    async verifyOtp(otp) {
      if (!API) throw new Error('Email OTP verification requires server API mode.');
      const d = await call('/auth/verify-otp', 'POST', { otp });
      if (d.user) {
        user = d.user;
        write(USER, user);
      }
      return d;
    },

    async otpPolicy() {
      if (!API) return null;
      return await call('/auth/otp-policy', 'GET');
    },

    async forgotPassword(email) {
      if (!API) throw new Error('Password recovery requires server API mode.');
      return await call('/auth/forgot-password', 'POST', { email: norm(email) });
    },

    async resetPassword(email, token, password, confirmPassword) {
      if (!API) throw new Error('Password recovery requires server API mode.');
      return await call('/auth/reset-password', 'POST', {
        email: norm(email), token, password, confirmPassword
      });
    },

    async clearSession() {
      if (API) { drop(TOKEN); drop(USER); drop('mindfort.v2'); }
      else drop(SESSION);
      user = null;
    },

    async logout() {
      if (API) {
        try { await call('/auth/logout', 'POST'); }
        catch (e) {
          // Only clear local credentials if the server confirms the session is already gone (401).
          // On 403 (Uninstall Protection active) or any other failure (SMTP/network/5xx),
          // keep the local session intact so logout restrictions can never be bypassed.
          if (!e || e.status !== 401) throw e;
        }
        drop(TOKEN); drop(USER); drop('mindfort.v2');
      }
      else drop(SESSION);
      user = null;
    },

    async remove() {
      if (!user) return;
      if (API) { await call('/auth/account', 'DELETE'); drop(TOKEN); drop(USER); drop('mindfort.v2'); }
      else { const u = read(USERS) || {}; delete u[user.email]; write(USERS, u); drop(SESSION); }
      user = null;
    }
  };
})();
