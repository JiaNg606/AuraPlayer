(function () {
  "use strict";
  const catalogApi = window.__lxCatalogModule;
  const proCore = window.__lxProCoreModule;
  const runtimes = new Map();

  function finish(callId, ok, payload) {
    try {
      AndroidLx.onResult(callId, ok, typeof payload === "string" ? payload : JSON.stringify(payload));
    } catch (_) {}
  }
  function errMessage(error) {
    if (!error) return "unknown error";
    if (typeof error === "string") return error;
    return error.message ? String(error.message) : String(error);
  }
  function decodeB64Utf8(b64) {
    const bin = atob(b64 || "");
    const bytes = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    return new TextDecoder("utf-8").decode(bytes);
  }
  function nativeRequestObject(request) {
    if (!window.AndroidLx || typeof window.AndroidLx.request !== "function") throw new Error("native bridge unavailable");
    const raw = window.AndroidLx.request(JSON.stringify(request));
    const answer = JSON.parse(raw);
    if (!answer || answer.ok === false) throw new Error((answer && answer.error) || "network error");
    return answer;
  }
  async function fetchText(url, options) {
    const opts = options || {};
    const headers = {};
    if (opts.referer) headers.referer = opts.referer;
    const answer = nativeRequestObject({
      url: String(url),
      method: (opts.method || "GET").toUpperCase(),
      headers,
      body: null,
      timeoutMs: opts.timeoutMs || 15000
    });
    if (answer.statusCode < 200 || answer.statusCode >= 300) throw new Error("HTTP " + answer.statusCode);
    return decodeB64Utf8(answer.body || "");
  }
  const catalog = catalogApi.createCatalog(fetchText);

  function parseArgs(args) {
    return (args || []).map((value) => (typeof value === "string" ? value : String(value == null ? "" : value)));
  }

  window.LxPro = {
    load(callId, id, codeB64, infoJson, timeoutMs) {
      (async () => {
        const script = decodeB64Utf8(codeB64);
        const info = JSON.parse(infoJson || "{}");
        const rt = createIsolatedRuntime();
        runtimes.set(String(id), rt);
        const result = await rt.load(script, info, Number(timeoutMs) || 12000);
        finish(callId, true, JSON.stringify(result));
      })().catch((error) => finish(callId, false, errMessage(error)));
    },
    call(callId, id, payloadJson, timeoutMs) {
      (async () => {
        const rt = runtimes.get(String(id));
        if (!rt) throw new Error("script not loaded");
        const payload = JSON.parse(payloadJson || "{}");
        const result = await rt.call(payload, Number(timeoutMs) || 12000);
        finish(callId, true, JSON.stringify(result === undefined ? null : result));
      })().catch((error) => finish(callId, false, errMessage(error)));
    },
    unload(id) {
      runtimes.delete(String(id));
      return true;
    },
    catalogOp(callId, op, argsJson) {
      (async () => {
        const args = JSON.parse(argsJson || "{}");
        let result;
        if (op === "searchSongs") {
          result = await catalog.searchSongs(args.platform, args.query, Number(args.limit) || 40, Number(args.offset) || 0);
        } else if (op === "searchMerged") {
          const platforms = Array.isArray(args.platforms) ? args.platforms : catalogApi.LX_PLATFORMS;
          const limit = Number(args.limit) || 40;
          const offset = Number(args.offset) || 0;
          const pages = [];
          for (const platform of platforms) {
            try {
              const page = await catalog.searchSongs(platform, args.query, limit + offset, 0);
              pages.push({ platform, ...page });
            } catch (_) {}
          }
          if (pages.length === 0) throw new Error("all platforms failed");
          result = proCore.mergeSongPages(pages, limit, offset);
        } else if (op === "charts") {
          result = await catalog.charts(args.platform);
        } else if (op === "tracks") {
          result = await catalog.tracks(args.id, Number(args.limit) || 50, Number(args.offset) || 0);
        } else if (op === "song") {
          result = await catalog.song(args.id);
        } else if (op === "lyric") {
          result = await catalog.lyric(args.id);
        } else {
          throw new Error("unknown catalog op: " + op);
        }
        finish(callId, true, JSON.stringify(result === undefined ? null : result));
      })().catch((error) => finish(callId, false, errMessage(error)));
    },
    ping(callId) {
      finish(callId, true, JSON.stringify({ pong: true }));
    }
  };
  try {
    AndroidLx.onReady();
  } catch (_) {}
})();
