(function(){
const require=function(){return {};};
const module={exports:{}};const exports=module.exports;
/*
 * 洛雪音源 Pro 的纯函数核心：音质降级链、跨平台合并去重、匹配打分、LX 数据解码。
 * 不依赖 Electron / 网络，便于 node 直接单测。
 */
"use strict";

const node_zlib = require("node:zlib");

/** Folia quality → 依次尝试的 LX musicUrl type。 */
const QUALITY_CHAIN = Object.freeze({
	standard: ["128k", "320k"],
	high: ["320k", "128k"],
	lossless: ["flac", "320k", "128k"],
	hires: ["flac24bit", "flac", "320k", "128k"]
});

const LX_QUALITY_LABEL = Object.freeze({
	"128k": "128k",
	"320k": "320k",
	flac: "无损",
	flac24bit: "Hi-Res"
});

const chainFor = (quality) => QUALITY_CHAIN[quality] ?? QUALITY_CHAIN.high;

/** 去掉括号里的附加信息、标点与空白，大小写归一；用于标题/歌手比对。 */
const normalizeText = (value) => {
	if (typeof value !== "string") return "";
	let text = value.normalize("NFKC").toLowerCase();
	text = text.replace(/\([^)]*\)|（[^）]*）|\[[^\]]*\]|【[^】]*】/g, " ");
	text = text.replace(/\b(feat|ft)\.?\s+[^,;|]*/gi, " ");
	text = text.replace(/[\s\u3000]+/g, "");
	text = text.replace(/[!-/:-@[-`{-~\u00b7\u2018-\u201f\u2026\u3001-\u303f\uff01-\uff5e]/g, "");
	return text;
};

const artistListOf = (song) => {
	const artists = Array.isArray(song?.artists) ? song.artists : [];
	const names = artists
		.map((artist) => (typeof artist === "string" ? artist : typeof artist?.name === "string" ? artist.name : ""))
		.map((name) => normalizeText(name))
		.filter(Boolean);
	if (names.length === 0 && typeof song?.artist === "string") {
		const one = normalizeText(song.artist);
		if (one) names.push(one);
	}
	return [...new Set(names)];
};

const artistTokens = (song) => {
	const names = artistListOf(song);
	const tokens = [];
	for (const name of names) {
		tokens.push(name);
		for (const part of name.split(/[、,&/]/)) if (part) tokens.push(part);
	}
	return [...new Set(tokens)];
};

/** 两首歌是否算「同一首」：标题归一相同、歌手有交集、时长接近（有时长时）。 */
const sameSong = (a, b) => {
	const titleA = normalizeText(a?.title);
	const titleB = normalizeText(b?.title);
	if (!titleA || !titleB || titleA !== titleB) return false;
	const artistsA = artistTokens(a);
	const artistsB = artistTokens(b);
	if (artistsA.length && artistsB.length && !artistsA.some((token) => artistsB.includes(token))) return false;
	const durationA = Number(a?.durationMs) || 0;
	const durationB = Number(b?.durationMs) || 0;
	if (durationA > 0 && durationB > 0 && Math.abs(durationA - durationB) > 6000) return false;
	return true;
};

const dice = (a, b) => {
	if (a === b) return 1;
	if (!a || !b) return 0;
	const len = a.length;
	const gramsA = new Map();
	for (let i = 0; i < len; i += 1) {
		const gram = a.slice(i, i + 2);
		gramsA.set(gram, (gramsA.get(gram) ?? 0) + 1);
	}
	let hits = 0;
	for (let i = 0; i < b.length; i += 1) {
		const gram = b.slice(i, i + 2);
		const left = gramsA.get(gram) ?? 0;
		if (left > 0) {
			hits += 1;
			gramsA.set(gram, left - 1);
		}
	}
	return (2 * hits) / (Math.max(len, 1) + Math.max(b.length, 1));
};

/** 候选打分：标题相似度 + 歌手命中 + 时长差罚分。 */
const scoreSong = (query, candidate) => {
	const title = normalizeText(query?.title);
	const other = normalizeText(candidate?.title);
	let titleScore = 0;
	if (title && other) {
		if (title === other) titleScore = 1;
		else if (title.includes(other) || other.includes(title)) titleScore = 0.9;
		else titleScore = dice(title, other);
	}
	const wantedArtists = artistTokens(query);
	const otherArtists = artistTokens(candidate);
	const artistHit = wantedArtists.length > 0 && otherArtists.length > 0 && wantedArtists.some((token) => otherArtists.includes(token));
	const durationA = Number(query?.durationMs) || 0;
	const durationB = Number(candidate?.durationMs) || 0;
	const durationDiff = durationA > 0 && durationB > 0 ? Math.abs(durationA - durationB) : -1;
	const score = titleScore + (artistHit ? 0.35 : 0) + (durationDiff >= 0 && durationDiff <= 3000 ? 0.15 : 0) -
		(durationDiff > 8000 ? 0.15 : 0);
	return { titleScore, artistHit, durationDiff, score };
};

/** 从候选里挑最像 query 的一首；不达标返回 null。 */
const pickBestMatch = (query, candidates, { minTitleScore = 0.72, requireArtist = true } = {}) => {
	let best = null;
	let bestScore = -Infinity;
	for (const item of Array.isArray(candidates) ? candidates : []) {
		if (!item || typeof item.title !== "string") continue;
		const scored = scoreSong(query, item);
		if (scored.titleScore < minTitleScore) continue;
		if (requireArtist && artistListOf(query).length > 0 && !scored.artistHit) continue;
		if (scored.durationDiff > 12000) continue;
		if (scored.score > bestScore) {
			best = item;
			bestScore = scored.score;
		}
	}
	return best;
};

/** 合并多平台搜索页：按名次轮转、跨平台去重，再切出 [offset, offset+limit)。 */
const mergeSongPages = (pages, limit, offset = 0) => {
	const list = (Array.isArray(pages) ? pages : []).filter((page) => page && Array.isArray(page.items));
	const byKey = new Map();
	const merged = [];
	const longest = list.reduce((max, page) => Math.max(max, page.items.length), 0);
	for (let index = 0; index < longest; index += 1) {
		for (const page of list) {
			const item = page.items[index];
			if (!item) continue;
			const key = [normalizeText(item.title), artistTokens(item).sort().join("+"), Math.round((Number(item.durationMs) || 0) / 3000)].join("|");
			const duplicate = byKey.get(key);
			if (duplicate) {
				duplicate.data.alternatives.push({ platform: page.platform, id: item.id });
				continue;
			}
			const entry = { ...item, data: { ...(item.data ?? {}), alternatives: [] } };
			byKey.set(key, entry);
			merged.push(entry);
		}
	}
	const total = list.reduce((sum, page) => sum + (Number(page.total) || 0), 0);
	const hasMore = list.some((page) => page.hasMore);
	return {
		items: merged.slice(offset, offset + limit),
		hasMore: hasMore || merged.length > offset + limit,
		...(total > 0 ? { total } : {}),
		mergedLength: merged.length
	};
};

/** LX「自定义源」列表里的 script：`gz_` + urlsafe-base64(zlib) 或直接脚本正文。 */
const decodeLxScript = (value) => {
	if (typeof value !== "string" || !value.trim()) return null;
	const text = value.trim();
	if (!text.startsWith("gz_")) return { code: text, gz: false };
	const base64 = text.slice(3).replace(/-/g, "+").replace(/_/g, "/");
	const padded = base64 + "=".repeat((4 - (base64.length % 4)) % 4);
	const code = node_zlib.inflateSync(Buffer.from(padded, "base64")).toString("utf8");
	return { code, gz: true };
};

/** 解析 LX Music 的 user_api.json（也接受单个脚本对象或 {userApis} 之外的数组）。 */
const parseLxUserApiJson = (text) => {
	let data;
	try {
		data = JSON.parse(text);
	} catch (error) {
		throw new Error(`不是合法的 JSON：${error.message}`);
	}
	const list = Array.isArray(data) ? data : Array.isArray(data?.userApis) ? data.userApis : data && typeof data === "object" ? [data] : [];
	const entries = [];
	for (const entry of list) {
		if (!entry || typeof entry !== "object") continue;
		let decoded;
		try {
			decoded = decodeLxScript(entry.script);
		} catch {
			continue;
		}
		if (!decoded?.code) continue;
		entries.push({
			name: typeof entry.name === "string" ? entry.name : "未命名脚本",
			description: typeof entry.description === "string" ? entry.description : "",
			version: typeof entry.version === "string" ? entry.version : "",
			author: typeof entry.author === "string" ? entry.author : "",
			homepage: typeof entry.homepage === "string" ? entry.homepage : "",
			code: decoded.code
		});
	}
	if (entries.length === 0) throw new Error("里面没有可导入的脚本");
	return entries;
};

/** 换源记忆的键：标题 + 歌手，跨平台稳定。 */
const memoryKeyOf = (song) => [normalizeText(song?.title), artistTokens(song).sort().join("+")].join("|");

module.exports = {
	QUALITY_CHAIN,
	LX_QUALITY_LABEL,
	chainFor,
	normalizeText,
	artistTokens,
	sameSong,
	scoreSong,
	pickBestMatch,
	mergeSongPages,
	decodeLxScript,
	parseLxUserApiJson,
	memoryKeyOf
};

window.__lxProCoreModule=module.exports;
})();
