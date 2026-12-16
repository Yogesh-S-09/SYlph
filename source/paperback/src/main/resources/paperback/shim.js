// Sylph's host for Paperback 0.8 sources: the `App` API they are built against
// (@paperback/types 0.8), on top of Sylph's browser-like runtime (fetch, timers, URL …).
// Kotlin (PaperbackRuntime) loads a bundle with __pbLoad, then calls the __pb* functions;
// results travel as JSON.
(function (g) {
  'use strict';
  const host = g.__host;

  // ------------------------------------------------------------------ requests
  function withParams(url, param) {
    if (param === undefined || param === null || param === '') return url;
    return url + String(param);
  }

  function formBody(data) {
    return Object.keys(data)
      .map((k) => encodeURIComponent(k) + '=' + encodeURIComponent(data[k] == null ? '' : String(data[k])))
      .join('&');
  }

  function headerValue(headers, name) {
    const key = Object.keys(headers).find((k) => k.toLowerCase() === name);
    return key === undefined ? undefined : headers[key];
  }

  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

  function createRequestManager(info) {
    info = info || {};
    const perSecond = Number(info.requestsPerSecond) > 0 ? Number(info.requestsPerSecond) : 0;
    const timeout = Number(info.requestTimeout) > 0 ? Number(info.requestTimeout) : 20000;
    const recent = [];

    async function throttle() {
      if (!perSecond) return;
      for (;;) {
        const now = Date.now();
        while (recent.length && now - recent[0] >= 1000) recent.shift();
        if (recent.length < perSecond) {
          recent.push(now);
          return;
        }
        await sleep(1000 - (now - recent[0]) + 5);
      }
    }

    async function intercepted(request) {
      let req = Object.assign({ method: 'GET', headers: {} }, request);
      req.headers = Object.assign({}, req.headers || {});
      const interceptor = info.interceptor;
      if (interceptor && typeof interceptor.interceptRequest === 'function') {
        req = (await interceptor.interceptRequest(req)) || req;
      }
      return req;
    }

    async function send(request) {
      const req = await intercepted(request);
      const headers = Object.assign({}, req.headers || {});
      if (Array.isArray(req.cookies) && req.cookies.length) {
        const cookies = req.cookies.map((c) => c.name + '=' + c.value).join('; ');
        const old = headerValue(headers, 'cookie');
        headers.cookie = old ? old + '; ' + cookies : cookies;
      }
      let body;
      if (req.data !== undefined && req.data !== null) {
        if (typeof req.data === 'string' || req.data instanceof ArrayBuffer || ArrayBuffer.isView(req.data)) {
          body = req.data;
        } else {
          const type = String(headerValue(headers, 'content-type') || '');
          if (type.includes('json')) {
            body = JSON.stringify(req.data);
          } else {
            body = formBody(req.data);
            if (!type) headers['content-type'] = 'application/x-www-form-urlencoded';
          }
        }
      }
      await throttle();
      const controller = typeof AbortController !== 'undefined' ? new AbortController() : null;
      const timer = controller ? setTimeout(() => controller.abort(), timeout) : null;
      let res;
      try {
        res = await fetch(withParams(req.url, req.param), {
          method: (req.method || 'GET').toUpperCase(),
          headers,
          body,
          signal: controller ? controller.signal : undefined,
        });
      } finally {
        if (timer !== null) clearTimeout(timer);
      }
      const bytes = new Uint8Array(await res.arrayBuffer());
      const text = new TextDecoder('utf-8').decode(bytes);
      const responseHeaders = {};
      res.headers.forEach((value, name) => {
        responseHeaders[name] = value;
      });
      let response = { data: text, rawData: bytes, status: res.status, headers: responseHeaders, request: req };
      const interceptor = info.interceptor;
      if (interceptor && typeof interceptor.interceptResponse === 'function') {
        response = (await interceptor.interceptResponse(response)) || response;
      }
      return response;
    }

    return {
      requestsPerSecond: perSecond,
      requestTimeout: timeout,
      interceptor: info.interceptor,
      async schedule(request, retryCount) {
        const tries = Math.max(1, (Number(retryCount) || 0) + 1);
        let last;
        for (let i = 0; i < tries; i++) {
          try {
            return await send(request);
          } catch (e) {
            last = e;
          }
        }
        throw last;
      },
      async getDefaultUserAgent() {
        return host.userAgent();
      },
      // What the reader asks for a page's image: the request after the source's interceptor.
      __intercept: intercepted,
    };
  }

  // ------------------------------------------------------------------ state
  function store(prefix) {
    return {
      async store(key, value) {
        if (value === undefined || value === null) host.storageDelete(prefix + key);
        else host.storageSet(prefix + key, JSON.stringify(value));
      },
      async retrieve(key) {
        const raw = host.storageGet(prefix + key);
        if (raw === null || raw === undefined) return undefined;
        try {
          return JSON.parse(raw);
        } catch (e) {
          return raw;
        }
      },
    };
  }

  function createSourceStateManager() {
    const state = store('state:');
    state.keychain = store('secure:');
    return state;
  }

  // ------------------------------------------------------------------ App
  // Most factories return what they are given (the app keeps plain objects); the rest are
  // settings forms (DUI), which Sylph doesn't show yet: they get inert stand-ins.
  const special = {
    createRequestManager,
    createSourceStateManager,
    createRequest: (info) => Object.assign({ method: 'GET', headers: {} }, info),
    createDUIBinding: (info) => info,
    createDUIForm: (info) => Object.assign({ sections: async () => [] }, info),
    createDUISection: (info) => Object.assign({ rows: async () => [] }, info),
    createDUINavigationButton: (info) => info,
    createRawData: (data) => data,
  };
  g.App = new Proxy(special, {
    get(target, name) {
      if (name in target) return target[name];
      if (typeof name === 'string' && name.startsWith('create')) return (info) => (info === undefined ? {} : info);
      return undefined;
    },
  });
  // Some bundles refer to these enums as globals instead of importing them.
  g.ContentRating = g.ContentRating || { EVERYONE: 'EVERYONE', MATURE: 'MATURE', ADULT: 'ADULT' };
  g.SourceIntents = g.SourceIntents || {
    MANGA_CHAPTERS: 1, MANGA_TRACKING: 2, HOMEPAGE_SECTIONS: 4, COLLECTION_MANAGEMENT: 8, CLOUDFLARE_BYPASS_REQUIRED: 16, SETTINGS_UI: 32,
  };

  // ------------------------------------------------------------------ the source
  let source = null;
  let info = null;
  let sourceId = null;

  g.__pbLoad = function (code) {
    delete g.Sources;
    // As Paperback runs a bundle: a global script whose `this` is the global object.
    new Function(code).call(g);
    const all = g.Sources;
    if (!all) throw new Error('This is not a Paperback source');
    const id = Object.keys(all).find((k) => typeof all[k] === 'function' && all[k + 'Info']);
    if (!id) throw new Error('The bundle has no source');
    sourceId = id;
    info = all[id + 'Info'];
    source = new all[id](g.__sylphLibs ? g.__sylphLibs.cheerio : undefined);
    return JSON.stringify({
      id,
      name: info.name || id,
      version: info.version || '',
      icon: info.icon || '',
      author: info.author || '',
      description: info.description || '',
      contentRating: info.contentRating || 'EVERYONE',
      websiteBaseURL: info.websiteBaseURL || '',
      language: info.language || '',
      intents: Number(info.intents) || 0,
      tags: (info.sourceTags || []).map((t) => t.text),
    });
  };

  function need(name) {
    if (!source) throw new Error('No source is loaded');
    if (typeof source[name] !== 'function') throw new Error(info.name + ' cannot ' + name);
    return source;
  }

  const str = (v) => (v === undefined || v === null ? null : String(v));

  function partial(m) {
    return {
      id: str(m.mangaId !== undefined ? m.mangaId : m.id),
      title: str(m.title) || '',
      image: str(m.image),
      subtitle: str(m.subtitle),
    };
  }

  function paged(r) {
    r = r || {};
    return { results: (r.results || []).map(partial), metadata: r.metadata === undefined ? null : r.metadata };
  }

  function time(t) {
    if (t === undefined || t === null) return null;
    if (t instanceof Date) return isNaN(t.getTime()) ? null : t.getTime();
    const d = new Date(t);
    return isNaN(d.getTime()) ? null : d.getTime();
  }

  g.__pbHome = async function () {
    const sections = new Map();
    const order = [];
    await need('getHomePageSections').getHomePageSections((s) => {
      if (!s || s.id === undefined) return;
      if (!sections.has(s.id)) order.push(s.id);
      sections.set(s.id, s);
    });
    return JSON.stringify(
      order.map((id) => {
        const s = sections.get(id);
        return {
          id: String(id),
          title: str(s.title) || String(id),
          type: str(s.type),
          containsMoreItems: !!s.containsMoreItems,
          items: (s.items || []).map(partial),
        };
      }),
    );
  };

  g.__pbViewMore = async function (sectionId, metadataJson) {
    const metadata = metadataJson === null ? undefined : JSON.parse(metadataJson);
    return JSON.stringify(paged(await need('getViewMoreItems').getViewMoreItems(sectionId, metadata)));
  };

  g.__pbSearch = async function (queryJson, metadataJson) {
    const q = JSON.parse(queryJson);
    const metadata = metadataJson === null ? undefined : JSON.parse(metadataJson);
    const tag = (t) => App.createTag({ id: t.id, label: t.label });
    const query = App.createSearchRequest({
      title: q.title,
      includedTags: (q.included || []).map(tag),
      excludedTags: (q.excluded || []).map(tag),
      includeOperator: 'AND',
      excludeOperator: 'OR',
      parameters: {},
    });
    return JSON.stringify(paged(await need('getSearchResults').getSearchResults(query, metadata)));
  };

  g.__pbTags = async function () {
    if (typeof source.getSearchTags !== 'function') return '[]';
    const sections = (await source.getSearchTags()) || [];
    return JSON.stringify(
      sections.map((s) => ({
        id: String(s.id),
        label: str(s.label) || String(s.id),
        tags: (s.tags || []).map((t) => ({ id: String(t.id), label: str(t.label) || String(t.id) })),
      })),
    );
  };

  g.__pbCanExclude = async function () {
    if (typeof source.supportsTagExclusion !== 'function') return 'false';
    return String(!!(await source.supportsTagExclusion()));
  };

  g.__pbDetails = async function (mangaId) {
    const manga = await need('getMangaDetails').getMangaDetails(mangaId);
    const m = (manga && manga.mangaInfo) || manga || {};
    const tags = [];
    for (const s of m.tags || []) for (const t of s.tags || []) tags.push(str(t.label) || String(t.id));
    return JSON.stringify({
      titles: (m.titles || []).map(String),
      image: str(m.image),
      author: str(m.author),
      artist: str(m.artist),
      desc: str(m.desc),
      status: str(m.status),
      hentai: !!m.hentai,
      tags,
    });
  };

  g.__pbChapters = async function (mangaId) {
    const chapters = (await need('getChapters').getChapters(mangaId)) || [];
    return JSON.stringify(
      chapters.map((c) => ({
        id: String(c.id),
        name: str(c.name),
        chapNum: typeof c.chapNum === 'number' ? c.chapNum : Number(c.chapNum),
        volume: c.volume === undefined || c.volume === null ? null : Number(c.volume),
        group: str(c.group),
        langCode: str(c.langCode),
        time: time(c.time),
        sortingIndex: typeof c.sortingIndex === 'number' ? c.sortingIndex : null,
      })),
    );
  };

  g.__pbPages = async function (mangaId, chapterId) {
    const details = await need('getChapterDetails').getChapterDetails(mangaId, chapterId);
    return JSON.stringify(((details && details.pages) || []).map(String));
  };

  // A page's (or cover's) image request after the source's interceptor: its address and headers.
  g.__pbImageRequest = async function (url) {
    const manager = source && source.requestManager;
    let req = { url, method: 'GET', headers: {} };
    if (manager && typeof manager.__intercept === 'function') req = await manager.__intercept(req);
    const headers = Object.assign({}, req.headers || {});
    if (Array.isArray(req.cookies) && req.cookies.length) {
      headers.cookie = req.cookies.map((c) => c.name + '=' + c.value).join('; ');
    }
    return JSON.stringify({ url: withParams(req.url, req.param), headers });
  };

  g.__pbShareUrl = async function (mangaId) {
    if (typeof source.getMangaShareUrl !== 'function') return null;
    return str(await source.getMangaShareUrl(mangaId));
  };
})(globalThis);
