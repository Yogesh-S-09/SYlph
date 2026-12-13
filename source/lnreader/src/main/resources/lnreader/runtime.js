// Sylph's host for LNReader plugins: the browser-like globals plugins expect and the modules
// they require(), on top of libs.js (cheerio, htmlparser2, dayjs, URL …). Runs once in each
// plugin's QuickJS context; `__host` is bound from Kotlin (PluginRuntime).
(function (g) {
  'use strict';
  const host = g.__host;
  const libs = g.__sylphLibs;

  // ---------------------------------------------------------------- console
  const show = (args) =>
    args
      .map((a) => {
        if (typeof a === 'string') return a;
        if (a instanceof Error) return a.stack || String(a);
        try {
          return JSON.stringify(a);
        } catch (e) {
          return String(a);
        }
      })
      .join(' ');
  g.console = {
    log: (...a) => host.log('log', show(a)),
    info: (...a) => host.log('info', show(a)),
    debug: (...a) => host.log('debug', show(a)),
    warn: (...a) => host.log('warn', show(a)),
    error: (...a) => host.log('error', show(a)),
    trace: () => {},
  };

  // ---------------------------------------------------------------- timers
  // A timer is a sleep on the host. Clearing one ends its sleep at once: a call only returns
  // when nothing is pending, so a cleared timer must not keep it waiting.
  let nextTimer = 1;
  const timers = new Set();
  g.setTimeout = function (fn, ms, ...args) {
    const id = nextTimer++;
    timers.add(id);
    host.sleep(id, Math.max(0, Number(ms) || 0)).then(() => {
      if (!timers.delete(id)) return;
      if (typeof fn === 'function') fn(...args);
    });
    return id;
  };
  g.setInterval = function (fn, ms, ...args) {
    const id = nextTimer++;
    timers.add(id);
    const tick = () =>
      host.sleep(id, Math.max(1, Number(ms) || 0)).then(() => {
        if (!timers.has(id)) return;
        try {
          if (typeof fn === 'function') fn(...args);
        } finally {
          if (timers.has(id)) tick();
        }
      });
    tick();
    return id;
  };
  g.clearTimeout = g.clearInterval = function (id) {
    if (timers.delete(id)) host.wake(id);
  };
  g.queueMicrotask = (fn) => {
    Promise.resolve().then(fn);
  };

  // ---------------------------------------------------------------- bytes
  const B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  const B64_INDEX = new Uint8Array(128);
  for (let i = 0; i < B64.length; i++) B64_INDEX[B64.charCodeAt(i)] = i;

  function bytesToBase64(bytes) {
    let out = '';
    let i = 0;
    for (; i + 2 < bytes.length; i += 3) {
      const n = (bytes[i] << 16) | (bytes[i + 1] << 8) | bytes[i + 2];
      out += B64[(n >> 18) & 63] + B64[(n >> 12) & 63] + B64[(n >> 6) & 63] + B64[n & 63];
    }
    if (i < bytes.length) {
      const n = (bytes[i] << 16) | ((i + 1 < bytes.length ? bytes[i + 1] : 0) << 8);
      out += B64[(n >> 18) & 63] + B64[(n >> 12) & 63];
      out += i + 1 < bytes.length ? B64[(n >> 6) & 63] + '=' : '==';
    }
    return out;
  }

  function base64ToBytes(text) {
    const clean = String(text).replace(/[^A-Za-z0-9+/]/g, '');
    const out = new Uint8Array(Math.floor((clean.length * 3) / 4));
    let o = 0;
    for (let i = 0; i < clean.length; i += 4) {
      const n =
        (B64_INDEX[clean.charCodeAt(i)] << 18) |
        (B64_INDEX[clean.charCodeAt(i + 1)] << 12) |
        ((i + 2 < clean.length ? B64_INDEX[clean.charCodeAt(i + 2)] : 0) << 6) |
        (i + 3 < clean.length ? B64_INDEX[clean.charCodeAt(i + 3)] : 0);
      out[o++] = (n >> 16) & 255;
      if (i + 2 < clean.length) out[o++] = (n >> 8) & 255;
      if (i + 3 < clean.length) out[o++] = n & 255;
    }
    return out.subarray(0, o);
  }

  function toBytes(data) {
    if (data instanceof Uint8Array) return data;
    if (data instanceof ArrayBuffer) return new Uint8Array(data);
    if (ArrayBuffer.isView(data)) return new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
    return utf8Encode(String(data));
  }

  function utf8Encode(text) {
    const out = [];
    for (let i = 0; i < text.length; i++) {
      let c = text.charCodeAt(i);
      if (c >= 0xd800 && c <= 0xdbff && i + 1 < text.length) {
        const d = text.charCodeAt(i + 1);
        if (d >= 0xdc00 && d <= 0xdfff) {
          c = 0x10000 + ((c - 0xd800) << 10) + (d - 0xdc00);
          i++;
        } else c = 0xfffd;
      } else if (c >= 0xd800 && c <= 0xdfff) c = 0xfffd;
      if (c < 0x80) out.push(c);
      else if (c < 0x800) out.push(0xc0 | (c >> 6), 0x80 | (c & 63));
      else if (c < 0x10000) out.push(0xe0 | (c >> 12), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63));
      else out.push(0xf0 | (c >> 18), 0x80 | ((c >> 12) & 63), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63));
    }
    return new Uint8Array(out);
  }

  function utf8Decode(bytes) {
    let out = '';
    let chunk = [];
    const flush = () => {
      out += String.fromCharCode.apply(null, chunk);
      chunk = [];
    };
    for (let i = 0; i < bytes.length; ) {
      const b = bytes[i];
      let c = 0xfffd;
      let n = 1;
      if (b < 0x80) c = b;
      else if (b >= 0xc2 && b < 0xe0 && i + 1 < bytes.length && (bytes[i + 1] & 0xc0) === 0x80) {
        c = ((b & 31) << 6) | (bytes[i + 1] & 63);
        n = 2;
      } else if (b >= 0xe0 && b < 0xf0 && i + 2 < bytes.length && (bytes[i + 1] & 0xc0) === 0x80 && (bytes[i + 2] & 0xc0) === 0x80) {
        c = ((b & 15) << 12) | ((bytes[i + 1] & 63) << 6) | (bytes[i + 2] & 63);
        n = 3;
        if (c < 0x800 || (c >= 0xd800 && c <= 0xdfff)) c = 0xfffd;
      } else if (
        b >= 0xf0 && b < 0xf5 && i + 3 < bytes.length &&
        (bytes[i + 1] & 0xc0) === 0x80 && (bytes[i + 2] & 0xc0) === 0x80 && (bytes[i + 3] & 0xc0) === 0x80
      ) {
        c = ((b & 7) << 18) | ((bytes[i + 1] & 63) << 12) | ((bytes[i + 2] & 63) << 6) | (bytes[i + 3] & 63);
        n = 4;
        if (c < 0x10000 || c > 0x10ffff) c = 0xfffd;
      }
      if (c >= 0x10000) {
        c -= 0x10000;
        chunk.push(0xd800 + (c >> 10), 0xdc00 + (c & 1023));
      } else chunk.push(c);
      if (chunk.length > 8000) flush();
      i += n;
    }
    flush();
    return out;
  }

  const isUtf8 = (label) => !label || /^(utf-?8|unicode-1-1-utf-8)$/i.test(String(label).trim());

  class TextEncoder {
    get encoding() {
      return 'utf-8';
    }
    encode(text = '') {
      return utf8Encode(String(text));
    }
  }
  class TextDecoder {
    constructor(label = 'utf-8') {
      this.encoding = String(label).toLowerCase();
    }
    decode(data) {
      if (data === undefined) return '';
      const bytes = toBytes(data);
      let text = isUtf8(this.encoding) ? utf8Decode(bytes) : host.decode(bytesToBase64(bytes), this.encoding);
      if (text.charCodeAt(0) === 0xfeff) text = text.slice(1);
      return text;
    }
  }
  g.TextEncoder = TextEncoder;
  g.TextDecoder = TextDecoder;

  // ---------------------------------------------------------------- Blob, FileReader
  class Blob {
    constructor(parts = [], options = {}) {
      const chunks = parts.map((p) => (p instanceof Blob ? p._bytes : toBytes(p)));
      const size = chunks.reduce((n, c) => n + c.length, 0);
      const bytes = new Uint8Array(size);
      let at = 0;
      for (const c of chunks) {
        bytes.set(c, at);
        at += c.length;
      }
      this._bytes = bytes;
      this.type = options.type ? String(options.type).toLowerCase() : '';
    }
    get size() {
      return this._bytes.length;
    }
    text() {
      return Promise.resolve(utf8Decode(this._bytes));
    }
    arrayBuffer() {
      return Promise.resolve(this._bytes.slice().buffer);
    }
    slice(start, end, type) {
      return new Blob([this._bytes.slice(start, end)], { type: type || this.type });
    }
  }
  class FileReader {
    constructor() {
      this.readyState = 0;
      this.result = null;
      this.error = null;
    }
    _finish(read) {
      Promise.resolve().then(() => {
        try {
          this.result = read();
          this.readyState = 2;
          if (typeof this.onload === 'function') this.onload({ target: this });
        } catch (e) {
          this.error = e;
          this.readyState = 2;
          if (typeof this.onerror === 'function') this.onerror({ target: this });
        }
        if (typeof this.onloadend === 'function') this.onloadend({ target: this });
      });
    }
    readAsDataURL(blob) {
      this._finish(() => 'data:' + (blob.type || 'application/octet-stream') + ';base64,' + bytesToBase64(blob._bytes));
    }
    readAsText(blob) {
      this._finish(() => utf8Decode(blob._bytes));
    }
    readAsArrayBuffer(blob) {
      this._finish(() => blob._bytes.slice().buffer);
    }
    abort() {}
  }
  g.Blob = Blob;
  g.FileReader = FileReader;

  // ---------------------------------------------------------------- AbortController
  const abortError = () => {
    const e = new Error('The operation was aborted.');
    e.name = 'AbortError';
    return e;
  };
  class AbortSignal {
    constructor() {
      this.aborted = false;
      this.reason = undefined;
      this.onabort = null;
      this._listeners = [];
    }
    addEventListener(type, fn) {
      if (type === 'abort' && typeof fn === 'function') this._listeners.push(fn);
    }
    removeEventListener(type, fn) {
      this._listeners = this._listeners.filter((f) => f !== fn);
    }
    throwIfAborted() {
      if (this.aborted) throw this.reason;
    }
    _abort(reason) {
      if (this.aborted) return;
      this.aborted = true;
      this.reason = reason === undefined ? abortError() : reason;
      const event = { type: 'abort', target: this };
      if (typeof this.onabort === 'function') this.onabort(event);
      for (const fn of this._listeners.slice()) fn(event);
    }
    static abort(reason) {
      const s = new AbortSignal();
      s._abort(reason);
      return s;
    }
  }
  class AbortController {
    constructor() {
      this.signal = new AbortSignal();
    }
    abort(reason) {
      this.signal._abort(reason);
    }
  }
  g.AbortSignal = AbortSignal;
  g.AbortController = AbortController;

  // ---------------------------------------------------------------- Headers, FormData
  class Headers {
    constructor(init) {
      this._map = new Map();
      if (!init) return;
      if (init instanceof Headers) init.forEach((v, k) => this.append(k, v));
      else if (Array.isArray(init)) init.forEach((pair) => this.append(pair[0], pair[1]));
      else if (typeof init === 'object') Object.keys(init).forEach((k) => init[k] != null && this.append(k, init[k]));
    }
    append(name, value) {
      const key = String(name).toLowerCase();
      const old = this._map.get(key);
      this._map.set(key, old === undefined ? String(value) : old + ', ' + String(value));
    }
    set(name, value) {
      this._map.set(String(name).toLowerCase(), String(value));
    }
    get(name) {
      const v = this._map.get(String(name).toLowerCase());
      return v === undefined ? null : v;
    }
    has(name) {
      return this._map.has(String(name).toLowerCase());
    }
    delete(name) {
      this._map.delete(String(name).toLowerCase());
    }
    forEach(fn, thisArg) {
      for (const [k, v] of this._map) fn.call(thisArg, v, k, this);
    }
    getSetCookie() {
      const v = this.get('set-cookie');
      return v ? v.split(/,(?=\s*[^;=,\s]+=)/).map((s) => s.trim()) : [];
    }
    entries() {
      return this._map.entries();
    }
    keys() {
      return this._map.keys();
    }
    values() {
      return this._map.values();
    }
    [Symbol.iterator]() {
      return this._map.entries();
    }
  }
  class FormData {
    constructor() {
      this._entries = [];
    }
    append(name, value) {
      this._entries.push([String(name), value instanceof Blob ? value : String(value)]);
    }
    set(name, value) {
      this.delete(name);
      this.append(name, value);
    }
    get(name) {
      const e = this._entries.find((x) => x[0] === String(name));
      return e ? e[1] : null;
    }
    getAll(name) {
      return this._entries.filter((x) => x[0] === String(name)).map((x) => x[1]);
    }
    has(name) {
      return this._entries.some((x) => x[0] === String(name));
    }
    delete(name) {
      this._entries = this._entries.filter((x) => x[0] !== String(name));
    }
    forEach(fn, thisArg) {
      for (const [k, v] of this._entries) fn.call(thisArg, v, k, this);
    }
    entries() {
      return this._entries.map((x) => [x[0], x[1]])[Symbol.iterator]();
    }
    keys() {
      return this._entries.map((x) => x[0])[Symbol.iterator]();
    }
    values() {
      return this._entries.map((x) => x[1])[Symbol.iterator]();
    }
    [Symbol.iterator]() {
      return this.entries();
    }
  }
  g.Headers = Headers;
  g.FormData = FormData;

  // ---------------------------------------------------------------- fetch
  const charsetOf = (contentType) => {
    const m = /charset\s*=\s*"?([^";\s]+)/i.exec(contentType || '');
    return m ? m[1] : '';
  };

  class Response {
    // `meta` comes from the host's fetch; a Response a plugin builds itself has a body instead.
    constructor(body, init, meta) {
      if (meta) {
        this.status = meta.status;
        this.statusText = meta.statusText || '';
        this.url = meta.url;
        this.redirected = !!meta.redirected;
        this.headers = new Headers(meta.headers);
        this._id = meta.id;
      } else {
        init = init || {};
        this.status = init.status === undefined ? 200 : init.status;
        this.statusText = init.statusText || '';
        this.url = '';
        this.redirected = false;
        this.headers = new Headers(init.headers);
        this._body = body == null ? new Uint8Array(0) : body instanceof Blob ? body._bytes : toBytes(body);
      }
      this.type = 'basic';
      this.bodyUsed = false;
    }
    get ok() {
      return this.status >= 200 && this.status < 300;
    }
    _bytes() {
      return this._body !== undefined ? this._body : base64ToBytes(host.bodyBase64(this._id));
    }
    _text(encoding) {
      this.bodyUsed = true;
      if (this._body !== undefined) {
        return isUtf8(encoding) ? utf8Decode(this._body) : host.decode(bytesToBase64(this._body), encoding);
      }
      return host.bodyText(this._id, encoding || charsetOf(this.headers.get('content-type')) || 'utf-8');
    }
    text() {
      try {
        return Promise.resolve(this._text());
      } catch (e) {
        return Promise.reject(e);
      }
    }
    json() {
      return this.text().then((t) => JSON.parse(t));
    }
    arrayBuffer() {
      this.bodyUsed = true;
      return Promise.resolve(this._bytes().slice().buffer);
    }
    blob() {
      this.bodyUsed = true;
      const type = (this.headers.get('content-type') || '').split(';')[0].trim();
      return Promise.resolve(new Blob([this._bytes()], { type }));
    }
    formData() {
      return Promise.reject(new TypeError('Response.formData() is not supported'));
    }
    clone() {
      const copy = Object.create(Response.prototype);
      Object.assign(copy, this);
      copy.headers = new Headers(this.headers);
      return copy;
    }
    static json(data, init) {
      const headers = new Headers(init && init.headers);
      if (!headers.has('content-type')) headers.set('content-type', 'application/json');
      return new Response(JSON.stringify(data), Object.assign({}, init, { headers }));
    }
  }
  g.Response = Response;

  class Request {
    constructor(input, init) {
      init = init || {};
      const from = input instanceof Request ? input : null;
      this.url = from ? from.url : String(input instanceof URL ? input.href : input);
      this.method = (init.method || (from && from.method) || 'GET').toUpperCase();
      this.headers = new Headers(init.headers || (from && from.headers));
      this.body = init.body !== undefined ? init.body : from ? from.body : null;
      this.signal = init.signal || (from && from.signal) || null;
      this.redirect = init.redirect || (from && from.redirect) || 'follow';
    }
  }
  g.Request = Request;

  function encodeBody(body, headers) {
    if (body == null) return null;
    if (typeof body === 'string') return { type: 'text', text: body };
    if (typeof URLSearchParams !== 'undefined' && body instanceof URLSearchParams) {
      if (!headers.has('content-type')) headers.set('content-type', 'application/x-www-form-urlencoded;charset=UTF-8');
      return { type: 'text', text: body.toString() };
    }
    if (body instanceof FormData) {
      const fields = [];
      body.forEach((v, k) => fields.push([k, v instanceof Blob ? utf8Decode(v._bytes) : String(v)]));
      return { type: 'form', fields };
    }
    if (body instanceof Blob) {
      if (body.type && !headers.has('content-type')) headers.set('content-type', body.type);
      return { type: 'base64', data: bytesToBase64(body._bytes) };
    }
    if (body instanceof ArrayBuffer || ArrayBuffer.isView(body)) return { type: 'base64', data: bytesToBase64(toBytes(body)) };
    return { type: 'text', text: String(body) };
  }

  let nextRequest = 1;
  g.fetch = function (input, init) {
    let request;
    try {
      request = new Request(input, init);
    } catch (e) {
      return Promise.reject(e);
    }
    const signal = request.signal;
    if (signal && signal.aborted) return Promise.reject(signal.reason);
    const id = nextRequest++;
    const headers = request.headers;
    const body = encodeBody(request.body, headers);
    const list = [];
    headers.forEach((v, k) => list.push([k, v]));
    const wire = JSON.stringify({ id, url: request.url, method: request.method, headers: list, body, redirect: request.redirect });
    let onAbort = null;
    const response = new Promise((resolve, reject) => {
      if (signal) {
        onAbort = () => {
          host.cancelFetch(id);
          reject(signal.reason);
        };
        signal.addEventListener('abort', onAbort);
      }
      host.fetch(wire).then(
        (meta) => resolve(new Response(null, null, JSON.parse(meta))),
        (e) => reject(new TypeError('Network request failed: ' + ((e && e.message) || e))),
      );
    });
    return signal ? response.finally(() => signal.removeEventListener('abort', onAbort)) : response;
  };

  // ---------------------------------------------------------------- @libs/fetch
  function withDefaults(init) {
    init = Object.assign({}, init);
    const headers = new Headers({
      'User-Agent': host.userAgent(),
      Connection: 'keep-alive',
      Accept: '*/*',
      'Accept-Language': '*',
      'Sec-Fetch-Mode': 'cors',
      'Cache-Control': 'max-age=0',
    });
    new Headers(init.headers).forEach((v, k) => headers.set(k, v));
    init.headers = headers;
    return init;
  }
  const fetchApi = (url, init) => g.fetch(url, withDefaults(init));
  async function fetchText(url, init, encoding) {
    try {
      const res = await fetchApi(url, init);
      if (!res.ok) return '';
      return res._text(encoding || 'utf-8');
    } catch (e) {
      return '';
    }
  }
  async function fetchProto() {
    throw new Error('This source uses protocol buffers, which Sylph does not support yet');
  }

  // ---------------------------------------------------------------- @libs/storage
  const storage = {
    set(key, value, expires) {
      const item = { created: Date.now(), value, expires: expires instanceof Date ? expires.getTime() : expires };
      host.storageSet(String(key), JSON.stringify(item));
    },
    get(key, raw) {
      const json = host.storageGet(String(key));
      if (json == null) return undefined;
      let item;
      try {
        item = JSON.parse(json);
      } catch (e) {
        return undefined;
      }
      if (!item || typeof item !== 'object') return undefined;
      if (item.expires && Date.now() > item.expires) {
        host.storageDelete(String(key));
        return undefined;
      }
      if (raw) return Object.assign({}, item, { created: new Date(item.created) });
      return item.value;
    },
    delete(key) {
      host.storageDelete(String(key));
    },
    clearAll() {
      host.storageClear();
    },
    getAllKeys() {
      return JSON.parse(host.storageKeys());
    },
  };
  // Filled by a WebView in LNReader; Sylph has none yet.
  const webStorage = { get: () => undefined };

  // ---------------------------------------------------------------- @libs/pluginError
  const PluginError = {
    Captcha: 'Captcha error, please open in webview',
    Cloudflare: 'Cloudflare is blocking requests. Try again later.',
    RateLimited: 'Too many requests (429). Please try again later.',
    NotFound: 'Not found (404).',
    NovelNotFound: 'Novel not found (404).',
    ChapterNotFound: 'Chapter not found (404).',
    AuthRequired: 'Authentication required. Please log in via WebView.',
    EmptyContent: 'No readable content was found.',
    InvalidResponse: 'Invalid response from source.',
    NetworkError: 'Could not reach site, please try to open in webview.',
  };
  const codes = Object.keys(PluginError).map((k) => PluginError[k]);
  function createPluginError(code, options) {
    options = options || {};
    const e = new Error(options.message || code);
    e.code = code;
    if (options.status !== undefined) e.status = options.status;
    if (options.url !== undefined) e.url = options.url;
    return e;
  }
  function httpError(status, options) {
    const code =
      status === 401 ? PluginError.AuthRequired
      : status === 403 || status === 503 ? PluginError.Cloudflare
      : status === 404 ? PluginError.NotFound
      : status === 429 ? PluginError.RateLimited
      : PluginError.NetworkError;
    const message = code === PluginError.NetworkError ? 'The site answered HTTP ' + status : undefined;
    return createPluginError(code, Object.assign({ status, message }, options));
  }
  function checkResponse(res, options) {
    options = options || {};
    if (res.ok) return res;
    if (res.status === 404 && options.search) return res;
    if (res.status === 404 && options.notFoundCode) throw createPluginError(options.notFoundCode, { status: 404, url: res.url });
    throw httpError(res.status, { url: res.url });
  }
  const CHALLENGE = /<title>\s*(Just a moment|Attention Required|Bot Verification|Checking your browser|DDoS-Guard|Verifying you are human)/i;
  const isChallengeHtml = (html) =>
    typeof html === 'string' && (CHALLENGE.test(html) || html.includes('cf-browser-verification') || html.includes('/cdn-cgi/challenge-platform/'));
  const bareHost = (url) => {
    try {
      return new URL(url).hostname.replace(/^www\./, '');
    } catch (e) {
      return '';
    }
  };
  function assertNoChallenge(html, requestUrl, responseUrl) {
    if (responseUrl && /(^|\.)(play\.google\.com|apps\.apple\.com)$/.test(bareHost(responseUrl))) {
      throw createPluginError(PluginError.InvalidResponse, { url: responseUrl });
    }
    if (isChallengeHtml(html)) throw createPluginError(PluginError.Captcha, { status: 403, url: responseUrl || requestUrl });
    if (requestUrl && responseUrl) {
      const from = bareHost(requestUrl);
      const to = bareHost(responseUrl);
      if (from && to && from !== to && !to.endsWith('.' + from) && !from.endsWith('.' + to)) {
        throw createPluginError(PluginError.Captcha, { status: 403, url: responseUrl });
      }
    }
  }
  const isPluginError = (e) => !!e && typeof e.code === 'string' && codes.indexOf(e.code) >= 0;

  // ---------------------------------------------------------------- modules
  function isUrlAbsolute(url) {
    if (url) {
      if (url.indexOf('//') === 0) return true;
      if (url.indexOf('://') === -1) return false;
      if (url.indexOf('.') === -1) return false;
      if (url.indexOf('/') === -1) return false;
      if (url.indexOf(':') > url.indexOf('/')) return false;
      if (url.indexOf('://') < url.indexOf('.')) return true;
    }
    return false;
  }
  const NovelStatus = {
    Unknown: 'Unknown',
    Ongoing: 'Ongoing',
    Completed: 'Completed',
    Licensed: 'Licensed',
    PublishingFinished: 'Publishing Finished',
    Cancelled: 'Cancelled',
    OnHiatus: 'On Hiatus',
    STUB: 'STUB',
    Inactive: 'Inactive',
  };
  const FilterTypes = {
    TextInput: 'Text',
    Picker: 'Picker',
    CheckboxGroup: 'Checkbox',
    Switch: 'Switch',
    ExcludableCheckboxGroup: 'XCheckbox',
    MultiText: 'MultiText',
  };
  const modules = {
    cheerio: libs.cheerio,
    htmlparser2: libs.htmlparser2,
    dayjs: libs.dayjs,
    urlencode: { encode: (s) => encodeURIComponent(s), decode: (s) => decodeURIComponent(s) },
    '@libs/fetch': { fetchApi, fetchText, fetchProto },
    '@libs/storage': { storage, localStorage: webStorage, sessionStorage: webStorage },
    '@libs/novelStatus': { NovelStatus },
    '@libs/filterInputs': { FilterTypes },
    '@libs/isAbsoluteUrl': { isUrlAbsolute },
    '@libs/defaultCover': { defaultCover: undefined },
    '@libs/pluginError': { PluginError, createPluginError, httpError, checkResponse, isChallengeHtml, assertNoChallenge, isPluginError },
    '@libs/aes': libs.aes,
    '@libs/utils': libs.utils,
  };
  function require(name) {
    if (Object.prototype.hasOwnProperty.call(modules, name)) return modules[name];
    throw new Error('Sylph does not provide the module "' + name + '" that this source needs');
  }

  // ---------------------------------------------------------------- plugin entry points
  // As LNReader loads a plugin: CommonJS with a free `exports`, whose default export is the plugin.
  g.__sylphLoad = function (code) {
    const factory = new Function('require', 'module', 'const exports = module.exports = {};\n' + code + '\n;return exports.default;');
    const plugin = factory(require, {});
    if (!plugin || typeof plugin !== 'object') throw new Error('The file is not an LNReader plugin');
    g.__plugin = plugin;
    return JSON.stringify({
      id: plugin.id,
      name: plugin.name,
      site: plugin.site,
      version: plugin.version,
      icon: plugin.icon,
      filters: plugin.filters || null,
      pluginSettings: plugin.pluginSettings || null,
      imageRequestInit: plugin.imageRequestInit || null,
      webStorageUtilized: !!plugin.webStorageUtilized,
      hasParsePage: typeof plugin.parsePage === 'function',
      hasResolveUrl: typeof plugin.resolveUrl === 'function',
    });
  };

  // Filter values for popularNovels: the plugin's defaults, with the user's choices on top.
  function filterValues(chosen) {
    const defs = g.__plugin.filters || {};
    const out = {};
    for (const key of Object.keys(defs)) {
      const def = defs[key] || {};
      const value = chosen && Object.prototype.hasOwnProperty.call(chosen, key) ? chosen[key] : def.value;
      out[key] = { type: def.type, value };
    }
    return out;
  }

  // Every call goes through here: arguments and the result travel as JSON.
  g.__sylphCall = async function (method, argsJson) {
    const plugin = g.__plugin;
    const args = JSON.parse(argsJson);
    let result;
    switch (method) {
      case 'popularNovels':
        result = await plugin.popularNovels(args[0], { showLatestNovels: !!args[1], filters: filterValues(args[2]) });
        break;
      case 'resolveUrl':
        if (typeof plugin.resolveUrl === 'function') {
          result = plugin.resolveUrl(args[0], args[1]);
        } else {
          result = isUrlAbsolute(args[0]) ? args[0] : new URL(args[0], plugin.site).href;
        }
        break;
      default:
        if (typeof plugin[method] !== 'function') throw new Error('This source cannot ' + method);
        result = await plugin[method](...args);
    }
    return JSON.stringify(result === undefined ? null : result);
  };
})(globalThis);
