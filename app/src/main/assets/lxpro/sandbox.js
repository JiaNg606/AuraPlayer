//#region sources/lxmusic/main/sandbox/constants.ts
/** 页面的地址；分区的 http(s) 全由 main 入口本地应答，这个主机名不会被解析。 */
const SANDBOX_ORIGIN = "https://lx-sandbox.invalid";
/** `lx.request` 发往的地址：main 入口接住，交给受控出口。 */
const REQUEST_PATH = "/__lx/request";
//#endregion
//#region sources/lxmusic/main/sandbox/lxUtils.ts
const MD5_S = [
	7,
	12,
	17,
	22,
	7,
	12,
	17,
	22,
	7,
	12,
	17,
	22,
	7,
	12,
	17,
	22,
	5,
	9,
	14,
	20,
	5,
	9,
	14,
	20,
	5,
	9,
	14,
	20,
	5,
	9,
	14,
	20,
	4,
	11,
	16,
	23,
	4,
	11,
	16,
	23,
	4,
	11,
	16,
	23,
	4,
	11,
	16,
	23,
	6,
	10,
	15,
	21,
	6,
	10,
	15,
	21,
	6,
	10,
	15,
	21,
	6,
	10,
	15,
	21
];
const MD5_K = (() => {
	const table = /* @__PURE__ */ new Uint32Array(64);
	for (let i = 0; i < 64; i += 1) table[i] = Math.floor(Math.abs(Math.sin(i + 1)) * 4294967296) >>> 0;
	return table;
})();
/** 标准 MD5，输入按 UTF-8 处理，输出 32 位小写十六进制。 */
const md5 = (input) => {
	const bytes = new TextEncoder().encode(input);
	const bitLen = BigInt(bytes.length) * 8n;
	const totalLength = (bytes.length + 8 >> 6) + 1 << 6;
	const buffer = new Uint8Array(totalLength);
	buffer.set(bytes);
	buffer[bytes.length] = 128;
	for (let i = 0; i < 8; i += 1) buffer[totalLength - 8 + i] = Number(bitLen >> BigInt(8 * i) & 255n);
	let a0 = 1732584193;
	let b0 = 4023233417;
	let c0 = 2562383102;
	let d0 = 271733878;
	const M = /* @__PURE__ */ new Uint32Array(16);
	for (let offset = 0; offset < totalLength; offset += 64) {
		for (let i = 0; i < 16; i += 1) {
			const p = offset + i * 4;
			M[i] = (buffer[p] | buffer[p + 1] << 8 | buffer[p + 2] << 16 | buffer[p + 3] << 24) >>> 0;
		}
		let a = a0;
		let b = b0;
		let c = c0;
		let d = d0;
		for (let i = 0; i < 64; i += 1) {
			let f;
			let g;
			if (i < 16) {
				f = b & c | ~b & d;
				g = i;
			} else if (i < 32) {
				f = d & b | ~d & c;
				g = (5 * i + 1) % 16;
			} else if (i < 48) {
				f = b ^ c ^ d;
				g = (3 * i + 5) % 16;
			} else {
				f = c ^ (b | ~d);
				g = 7 * i % 16;
			}
			const sum = a + f + MD5_K[i] + M[g] | 0;
			const shifted = sum << MD5_S[i] | sum >>> 32 - MD5_S[i] | 0;
			a = d;
			d = c;
			c = b;
			b = b + shifted | 0;
		}
		a0 = a0 + a | 0;
		b0 = b0 + b | 0;
		c0 = c0 + c | 0;
		d0 = d0 + d | 0;
	}
	const toHex = (value) => {
		let out = "";
		for (let i = 0; i < 4; i += 1) out += (value >>> i * 8 & 255).toString(16).padStart(2, "0");
		return out;
	};
	return toHex(a0) + toHex(b0) + toHex(c0) + toHex(d0);
};
const bytesToString = (buffer, format) => {
	const enc = (format || "utf-8").toLowerCase();
	if (enc === "hex") return Array.from(buffer).map((b) => b.toString(16).padStart(2, "0")).join("");
	if (enc === "base64") {
		let s = "";
		for (let i = 0; i < buffer.length; i++) s += String.fromCharCode(buffer[i]);
		return btoa(s);
	}
	if (enc === "latin1" || enc === "binary" || enc === "ascii") {
		let s = "";
		for (let i = 0; i < buffer.length; i++) s += String.fromCharCode(buffer[i]);
		return s;
	}
	return new TextDecoder().decode(buffer);
};
/** Uint8Array + Node Buffer 里的 toString(encoding)，音源的 md5/base64 处理全靠它。 */
var LxBuffer = class extends Uint8Array {
	toString(encoding, start = 0, end = this.length) {
		return bytesToString(this.subarray(start, end), encoding);
	}
};
const toLxBuffer = (input, encoding) => {
	if (typeof input === "string") {
		const enc = (encoding || "utf-8").toLowerCase();
		if (enc === "hex") {
			const clean = input.replace(/[^0-9a-fA-F]/g, "");
			const out = new LxBuffer(clean.length >> 1);
			for (let i = 0; i < out.length; i++) out[i] = parseInt(clean.slice(i * 2, i * 2 + 2), 16);
			return out;
		}
		if (enc === "base64") {
			const bin = atob(input);
			const out = new LxBuffer(bin.length);
			for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
			return out;
		}
		if (enc === "latin1" || enc === "binary" || enc === "ascii") {
			const out = new LxBuffer(input.length);
			for (let i = 0; i < input.length; i++) out[i] = input.charCodeAt(i) & 255;
			return out;
		}
		return new LxBuffer(new TextEncoder().encode(input));
	}
	if (Array.isArray(input)) return new LxBuffer(input);
	return new LxBuffer(input);
};
const bufferApi = {
	from: (input, encoding) => toLxBuffer(input, encoding),
	bufToString: (buffer, format) => bytesToString(buffer, format),
	concat(list) {
		const out = new LxBuffer(list.reduce((sum, item) => sum + item.length, 0));
		let offset = 0;
		for (const item of list) {
			out.set(item, offset);
			offset += item.length;
		}
		return out;
	}
};
const AES_SBOX = new Uint8Array([
	99,
	124,
	119,
	123,
	242,
	107,
	111,
	197,
	48,
	1,
	103,
	43,
	254,
	215,
	171,
	118,
	202,
	130,
	201,
	125,
	250,
	89,
	71,
	240,
	173,
	212,
	162,
	175,
	156,
	164,
	114,
	192,
	183,
	253,
	147,
	38,
	54,
	63,
	247,
	204,
	52,
	165,
	229,
	241,
	113,
	216,
	49,
	21,
	4,
	199,
	35,
	195,
	24,
	150,
	5,
	154,
	7,
	18,
	128,
	226,
	235,
	39,
	178,
	117,
	9,
	131,
	44,
	26,
	27,
	110,
	90,
	160,
	82,
	59,
	214,
	179,
	41,
	227,
	47,
	132,
	83,
	209,
	0,
	237,
	32,
	252,
	177,
	91,
	106,
	203,
	190,
	57,
	74,
	76,
	88,
	207,
	208,
	239,
	170,
	251,
	67,
	77,
	51,
	133,
	69,
	249,
	2,
	127,
	80,
	60,
	159,
	168,
	81,
	163,
	64,
	143,
	146,
	157,
	56,
	245,
	188,
	182,
	218,
	33,
	16,
	255,
	243,
	210,
	205,
	12,
	19,
	236,
	95,
	151,
	68,
	23,
	196,
	167,
	126,
	61,
	100,
	93,
	25,
	115,
	96,
	129,
	79,
	220,
	34,
	42,
	144,
	136,
	70,
	238,
	184,
	20,
	222,
	94,
	11,
	219,
	224,
	50,
	58,
	10,
	73,
	6,
	36,
	92,
	194,
	211,
	172,
	98,
	145,
	149,
	228,
	121,
	231,
	200,
	55,
	109,
	141,
	213,
	78,
	169,
	108,
	86,
	244,
	234,
	101,
	122,
	174,
	8,
	186,
	120,
	37,
	46,
	28,
	166,
	180,
	198,
	232,
	221,
	116,
	31,
	75,
	189,
	139,
	138,
	112,
	62,
	181,
	102,
	72,
	3,
	246,
	14,
	97,
	53,
	87,
	185,
	134,
	193,
	29,
	158,
	225,
	248,
	152,
	17,
	105,
	217,
	142,
	148,
	155,
	30,
	135,
	233,
	206,
	85,
	40,
	223,
	140,
	161,
	137,
	13,
	191,
	230,
	66,
	104,
	65,
	153,
	45,
	15,
	176,
	84,
	187,
	22
]);
const AES_INV_SBOX = (() => {
	const table = /* @__PURE__ */ new Uint8Array(256);
	for (let i = 0; i < 256; i += 1) table[AES_SBOX[i]] = i;
	return table;
})();
const AES_RCON = [
	0,
	1,
	2,
	4,
	8,
	16,
	32,
	64,
	128,
	27,
	54,
	108,
	216,
	171,
	77
];
const gmul = (a, b) => {
	let p = 0;
	let x = a;
	let y = b;
	for (let i = 0; i < 8; i += 1) {
		if (y & 1) p ^= x;
		const hi = x & 128;
		x = x << 1 & 255;
		if (hi) x ^= 27;
		y >>= 1;
	}
	return p;
};
const expandAesKey = (key) => {
	if (![
		16,
		24,
		32
	].includes(key.length)) throw new Error(`AES key 长度不合法：${key.length}`);
	const nk = key.length / 4;
	const rounds = nk + 6;
	const words = 4 * (rounds + 1);
	const w = new Uint8Array(words * 4);
	w.set(key);
	let rcon = 0;
	for (let i = nk; i < words; i += 1) {
		let t0 = w[(i - 1) * 4];
		let t1 = w[(i - 1) * 4 + 1];
		let t2 = w[(i - 1) * 4 + 2];
		let t3 = w[(i - 1) * 4 + 3];
		if (i % nk === 0) {
			const tmp = t0;
			rcon += 1;
			t0 = AES_SBOX[t1] ^ AES_RCON[rcon];
			t1 = AES_SBOX[t2];
			t2 = AES_SBOX[t3];
			t3 = AES_SBOX[tmp];
		} else if (nk > 6 && i % nk === 4) {
			t0 = AES_SBOX[t0];
			t1 = AES_SBOX[t1];
			t2 = AES_SBOX[t2];
			t3 = AES_SBOX[t3];
		}
		w[i * 4] = w[(i - nk) * 4] ^ t0;
		w[i * 4 + 1] = w[(i - nk) * 4 + 1] ^ t1;
		w[i * 4 + 2] = w[(i - nk) * 4 + 2] ^ t2;
		w[i * 4 + 3] = w[(i - nk) * 4 + 3] ^ t3;
	}
	return {
		roundKeys: w,
		rounds
	};
};
const addRoundKey = (state, roundKeys, round) => {
	const base = round * 16;
	for (let i = 0; i < 16; i += 1) state[i] ^= roundKeys[base + i];
};
const shiftRows = (state) => {
	for (let r = 1; r < 4; r += 1) {
		const row = [
			state[r],
			state[r + 4],
			state[r + 8],
			state[r + 12]
		];
		for (let c = 0; c < 4; c += 1) state[r + 4 * c] = row[(c + r) % 4];
	}
};
const invShiftRows = (state) => {
	for (let r = 1; r < 4; r += 1) {
		const row = [
			state[r],
			state[r + 4],
			state[r + 8],
			state[r + 12]
		];
		for (let c = 0; c < 4; c += 1) state[r + 4 * c] = row[(c - r + 4) % 4];
	}
};
const mixColumns = (state) => {
	for (let c = 0; c < 4; c += 1) {
		const i = c * 4;
		const a0 = state[i], a1 = state[i + 1], a2 = state[i + 2], a3 = state[i + 3];
		state[i] = gmul(a0, 2) ^ gmul(a1, 3) ^ a2 ^ a3;
		state[i + 1] = a0 ^ gmul(a1, 2) ^ gmul(a2, 3) ^ a3;
		state[i + 2] = a0 ^ a1 ^ gmul(a2, 2) ^ gmul(a3, 3);
		state[i + 3] = gmul(a0, 3) ^ a1 ^ a2 ^ gmul(a3, 2);
	}
};
const invMixColumns = (state) => {
	for (let c = 0; c < 4; c += 1) {
		const i = c * 4;
		const a0 = state[i], a1 = state[i + 1], a2 = state[i + 2], a3 = state[i + 3];
		state[i] = gmul(a0, 14) ^ gmul(a1, 11) ^ gmul(a2, 13) ^ gmul(a3, 9);
		state[i + 1] = gmul(a0, 9) ^ gmul(a1, 14) ^ gmul(a2, 11) ^ gmul(a3, 13);
		state[i + 2] = gmul(a0, 13) ^ gmul(a1, 9) ^ gmul(a2, 14) ^ gmul(a3, 11);
		state[i + 3] = gmul(a0, 11) ^ gmul(a1, 13) ^ gmul(a2, 9) ^ gmul(a3, 14);
	}
};
const encryptBlock = (block, roundKeys, rounds) => {
	const s = Uint8Array.from(block);
	addRoundKey(s, roundKeys, 0);
	for (let round = 1; round <= rounds; round += 1) {
		for (let i = 0; i < 16; i += 1) s[i] = AES_SBOX[s[i]];
		shiftRows(s);
		if (round !== rounds) mixColumns(s);
		addRoundKey(s, roundKeys, round);
	}
	return s;
};
const decryptBlock = (block, roundKeys, rounds) => {
	const s = Uint8Array.from(block);
	addRoundKey(s, roundKeys, rounds);
	for (let round = rounds - 1; round >= 0; round -= 1) {
		invShiftRows(s);
		for (let i = 0; i < 16; i += 1) s[i] = AES_INV_SBOX[s[i]];
		addRoundKey(s, roundKeys, round);
		if (round !== 0) invMixColumns(s);
	}
	return s;
};
/** pkcs7 补齐到 16 字节。 */
const pkcs7Pad = (data) => {
	const pad = 16 - data.length % 16;
	const out = new Uint8Array(data.length + pad);
	out.set(data);
	out.fill(pad, data.length);
	return out;
};
const pkcs7Unpad = (data) => {
	const pad = data[data.length - 1];
	if (pad <= 0 || pad > 16 || pad > data.length) return data;
	return data.subarray(0, data.length - pad);
};
const aesCipher = (input, mode, key, iv, decrypt) => {
	const normalized = mode.toLowerCase().replace(/^aes-\d+-/, "");
	const { roundKeys, rounds } = expandAesKey(key);
	const processBlock = decrypt ? decryptBlock : encryptBlock;
	const data = decrypt ? input : pkcs7Pad(input);
	if (normalized === "ecb") {
		const out = new Uint8Array(data.length);
		for (let offset = 0; offset < data.length; offset += 16) out.set(processBlock(data.subarray(offset, offset + 16), roundKeys, rounds), offset);
		return decrypt ? new LxBuffer(pkcs7Unpad(out)) : new LxBuffer(out);
	}
	if (normalized !== "cbc") throw new Error(`unsupported AES mode: ${mode}`);
	if (iv.length < 16) throw new Error("AES-CBC needs a 16-byte iv");
	const out = new Uint8Array(data.length);
	let prev = Uint8Array.from(iv.subarray(0, 16));
	for (let offset = 0; offset < data.length; offset += 16) {
		const block = data.subarray(offset, offset + 16);
		if (decrypt) {
			const plain = processBlock(block, roundKeys, rounds);
			for (let i = 0; i < 16; i += 1) out[offset + i] = plain[i] ^ prev[i];
			prev = Uint8Array.from(block);
		} else {
			const xored = /* @__PURE__ */ new Uint8Array(16);
			for (let i = 0; i < 16; i += 1) xored[i] = block[i] ^ prev[i];
			const cipher = processBlock(xored, roundKeys, rounds);
			out.set(cipher, offset);
			prev = Uint8Array.from(cipher);
		}
	}
	return decrypt ? new LxBuffer(pkcs7Unpad(out)) : new LxBuffer(out);
};
const bytesToBigInt = (bytes) => {
	let value = 0n;
	for (const byte of bytes) value = value << 8n | BigInt(byte);
	return value;
};
const bigIntToBytes = (value, length) => {
	const out = new Uint8Array(length);
	let rest = value;
	for (let i = length - 1; i >= 0; i -= 1) {
		out[i] = Number(rest & 255n);
		rest >>= 8n;
	}
	return out;
};
const modPow = (base, exponent, modulus) => {
	let result = 1n;
	let b = base % modulus;
	let e = exponent;
	while (e > 0n) {
		if (e & 1n) result = result * b % modulus;
		b = b * b % modulus;
		e >>= 1n;
	}
	return result;
};
const pemToDer = (pem) => {
	const body = pem.replace(/-----[^-]+-----/g, "").replace(/\s+/g, "");
	const bin = atob(body);
	const out = new Uint8Array(bin.length);
	for (let i = 0; i < bin.length; i += 1) out[i] = bin.charCodeAt(i);
	return out;
};
/** 从 SubjectPublicKeyInfo（或裸 RSAPublicKey）里取 n / e。 */
const parseRsaPublicKey = (der) => {
	let offset = 0;
	const readLength = () => {
		let length = der[offset++];
		if (length & 128) {
			const count = length & 127;
			length = 0;
			for (let i = 0; i < count; i += 1) length = length << 8 | der[offset++];
		}
		return length;
	};
	const readInteger = () => {
		if (der[offset++] !== 2) throw new Error("RSA 公钥格式不对（不是 INTEGER）。");
		const length = readLength();
		const value = der.subarray(offset, offset + length);
		offset += length;
		return value[0] === 0 ? value.subarray(1) : value;
	};
	if (der[offset++] !== 48) throw new Error("RSA 公钥格式不对（不是 SEQUENCE）。");
	readLength();
	if (der[offset] === 48) {
		offset += 1;
		const algorithmLength = readLength();
		offset += algorithmLength;
		if (der[offset++] !== 3) throw new Error("RSA 公钥格式不对（不是 BIT STRING）。");
		readLength();
		offset += 1;
		if (der[offset++] !== 48) throw new Error("RSA 公钥格式不对（内层不是 SEQUENCE）。");
		readLength();
	}
	return {
		modulus: bytesToBigInt(readInteger()),
		exponent: bytesToBigInt(readInteger())
	};
};
const rsaEncrypt = (input, publicKey) => {
	const { modulus, exponent } = parseRsaPublicKey(pemToDer(publicKey));
	const size = Math.ceil(modulus.toString(16).length / 2);
	const message = bytesToBigInt(input);
	if (message >= modulus) throw new Error("RSA message too long");
	return new LxBuffer(bigIntToBytes(modPow(message, exponent, modulus), size));
};
const cryptoApi = {
	md5,
	randomBytes(size) {
		const arr = new LxBuffer(size);
		for (let offset = 0; offset < size; offset += 65536) crypto.getRandomValues(arr.subarray(offset, Math.min(size, offset + 65536)));
		return arr;
	},
	aesEncrypt(buffer, mode = "aes-128-cbc", key = "", iv = "") {
		return aesCipher(toLxBuffer(buffer), mode, toLxBuffer(key), toLxBuffer(iv), false);
	},
	aesDecrypt(buffer, mode = "aes-128-cbc", key = "", iv = "") {
		return aesCipher(toLxBuffer(buffer), mode, toLxBuffer(key), toLxBuffer(iv), true);
	},
	rsaEncrypt(buffer, key) {
		return rsaEncrypt(toLxBuffer(buffer), key);
	}
};
/** LX 的 zlib 默认是 zlib 格式（带 0x78 头）；个别脚本给的是裸 deflate，兜一下。 */
const pipeThrough = async (data, stream) => {
	const writer = stream.writable.getWriter();
	writer.write(data).then(() => writer.close()).catch(() => void 0);
	return new Uint8Array(await new Response(stream.readable).arrayBuffer());
};
/** `lx.utils`。 */
const lxUtils = {
	buffer: bufferApi,
	crypto: cryptoApi,
	zlib: {
		async inflate(data, options) {
			const input = toLxBuffer(data);
			let out;
			try {
				out = await pipeThrough(input, new DecompressionStream("deflate"));
			} catch {
				out = await pipeThrough(input, new DecompressionStream("deflate-raw"));
			}
			const buffer = new LxBuffer(out);
			return options?.to === "string" ? bytesToString(buffer, "utf-8") : buffer;
		},
		async deflate(data, options) {
			const buffer = new LxBuffer(await pipeThrough(toLxBuffer(data), new CompressionStream("deflate")));
			return options?.to === "string" ? bytesToString(buffer, "base64") : buffer;
		}
	}
};
//#endregion
//#region sources/lxmusic/main/sandbox/runtime.ts
const EVENT_NAMES = {
	inited: "inited",
	request: "request",
	updateAlert: "updateAlert"
};
const toBase64 = (bytes) => new LxBuffer(bytes).toString("base64");
/** 请求正文与它带出的 content-type：`form` 是表单编码，`formData` 是 multipart，对象是 JSON。 */
const encodeBody = async (options) => {
	if (options.form && typeof options.form === "object") {
		const params = new URLSearchParams();
		for (const [key, value] of Object.entries(options.form)) params.set(key, String(value));
		return {
			body: toLxBuffer(params.toString()),
			contentType: "application/x-www-form-urlencoded"
		};
	}
	if (options.formData && typeof options.formData === "object") {
		const data = new FormData();
		for (const [key, value] of Object.entries(options.formData)) data.append(key, value instanceof Blob ? value : String(value));
		const encoded = new Response(data);
		return {
			body: new Uint8Array(await encoded.arrayBuffer()),
			contentType: encoded.headers.get("content-type")
		};
	}
	const { body } = options;
	if (body === void 0 || body === null) return {
		body: null,
		contentType: null
	};
	if (typeof body === "string") return {
		body: toLxBuffer(body),
		contentType: null
	};
	if (body instanceof Uint8Array) return {
		body,
		contentType: null
	};
	if (body instanceof ArrayBuffer) return {
		body: new Uint8Array(body),
		contentType: null
	};
	return {
		body: toLxBuffer(JSON.stringify(body)),
		contentType: "application/json"
	};
};
const textOf = (bytes) => new TextDecoder().decode(bytes);
/** 建一个 `lx.request`：回调收 `(err, resp, body)`，返回取消函数，和洛雪桌面版一样。 */
const createLxRequest = (transport) => (url, optionsOrCallback, maybeCallback) => {
	const options = optionsOrCallback && typeof optionsOrCallback === "object" ? optionsOrCallback : {};
	const callback = typeof optionsOrCallback === "function" ? optionsOrCallback : maybeCallback;
	const controller = new AbortController();
	let settled = false;
	const finish = (...args) => {
		if (settled) return;
		settled = true;
		try {
			callback?.(...args);
		} catch (error) {
			console.warn("[lx] request callback threw", error);
		}
	};
	(async () => {
		const { body, contentType } = await encodeBody(options);
		const headers = {};
		for (const [name, value] of Object.entries(options.headers ?? {})) if (typeof value === "string" || typeof value === "number" || typeof value === "boolean") headers[name] = String(value);
		if (contentType && !Object.keys(headers).some((name) => name.toLowerCase() === "content-type")) headers["content-type"] = contentType;
		const answer = await transport({
			url: String(url),
			method: (typeof options.method === "string" && options.method ? options.method : "GET").toUpperCase(),
			headers,
			body: body ? toBase64(body) : null,
			timeoutMs: Number.isFinite(options.timeout) && Number(options.timeout) > 0 ? Number(options.timeout) : 15e3
		}, controller.signal);
		const bytes = toLxBuffer(answer.body, "base64");
		const raw = textOf(bytes);
		let parsed;
		try {
			parsed = JSON.parse(raw);
		} catch {
			parsed = raw;
		}
		finish(null, {
			statusCode: answer.statusCode,
			statusMessage: answer.statusMessage,
			headers: answer.headers,
			bytes: bytes.length,
			raw: bytes,
			body: parsed
		}, parsed);
	})().catch((error) => finish(error instanceof Error ? error : new Error(String(error))));
	return () => {
		controller.abort();
		finish(/* @__PURE__ */ new Error("request aborted"));
	};
};
/** Android WebView 内由原生 OkHttp 代发请求（同步阻塞 JS 线程，避免 CORS 与 POST body 限制）。 */
const pageTransport = async (request, signal) => {
	if (signal && signal.aborted) throw new Error("request aborted");
	if (!globalThis.AndroidLx || typeof globalThis.AndroidLx.request !== "function") throw new Error("native bridge unavailable");
	const raw = globalThis.AndroidLx.request(JSON.stringify(request));
	let answer;
	try { answer = JSON.parse(raw); } catch { throw new Error("invalid native response"); }
	if (!answer || answer.ok === false) throw new Error(answer && answer.error ? answer.error : "request failed");
	return answer;
};
const MAX_URL_CHARS = 4096;
const MAX_LYRIC_CHARS = 1e6;
/**
* 交回 main 入口之前把结果裁成它认的样子：一个地址，或歌词的三个字符串。main 入口照样自己校验；这里裁是为了
* 不让一个巨大的返回值整个搬进主进程。
*/
const clipResult = (result) => {
	if (typeof result === "string") return result.slice(0, MAX_URL_CHARS);
	if (typeof result !== "object" || result === null) return null;
	const out = {};
	const source = result;
	if (typeof source.url === "string") out.url = source.url.slice(0, MAX_URL_CHARS);
	for (const key of [
		"lyric",
		"tlyric",
		"rlyric",
		"lxlyric"
	]) {
		const value = source[key];
		if (typeof value === "string") out[key] = value.slice(0, MAX_LYRIC_CHARS);
	}
	return out;
};
/** 在 `scope`（页面的 globalThis）上装好运行环境。 */
const installLxRuntime = (scope, transport = pageTransport) => {
	const handlers = /* @__PURE__ */ new Map();
	let declared = null;
	let inited = false;
	let failure = null;
	let wake = () => void 0;
	const callHandler = (handler, payload, timeoutMs) => new Promise((resolve, reject) => {
		let settled = false;
		const timer = setTimeout(() => settle(() => reject(/* @__PURE__ */ new Error("the script did not answer in time"))), timeoutMs);
		const settle = (act) => {
			if (settled) return;
			settled = true;
			clearTimeout(timer);
			act();
		};
		const fail = (error) => settle(() => reject(error instanceof Error ? error : new Error(String(error))));
		let returned;
		try {
			returned = handler(payload, (error, result) => error ? fail(error) : settle(() => resolve(result)));
		} catch (error) {
			fail(error);
			return;
		}
		if (returned && typeof returned.then === "function") returned.then((value) => {
			if (value !== void 0 && value !== null) settle(() => resolve(value));
		}, fail);
		else if (returned !== void 0) settle(() => resolve(returned));
	});
	return {
		async load(script, info, timeoutMs) {
			scope.lx = {
				version: "2.0.0",
				env: "desktop",
				currentScriptInfo: {
					...info,
					rawScript: script
				},
				EVENT_NAMES,
				request: createLxRequest(transport),
				on: (event, handler) => {
					if (typeof handler === "function") {
						const list = handlers.get(String(event)) ?? [];
						list.push(handler);
						handlers.set(String(event), list);
					}
					return Promise.resolve();
				},
				send: (event, data) => {
					if (event === EVENT_NAMES.inited) {
						declared = data?.sources ?? null;
						inited = true;
						wake();
					}
					return Promise.resolve();
				},
				utils: lxUtils
			};
			const ready = new Promise((resolve) => {
				wake = resolve;
			});
			try {
				const returned = new Function(`"use strict";\n${script}\n`)();
				if (returned && typeof returned.then === "function") returned.then(void 0, (error) => {
					failure ??= error instanceof Error ? error.message : String(error);
					wake();
				});
			} catch (error) {
				throw new Error(`the script threw: ${error instanceof Error ? error.message : String(error)}`, { cause: error });
			}
			await Promise.race([ready, new Promise((resolve) => {
				setTimeout(resolve, timeoutMs);
			})]);
			if (!inited) throw new Error(failure ? `the script failed: ${failure}` : "the script did not send \"inited\"");
			if (!handlers.get(EVENT_NAMES.request)?.length) throw new Error("the script registered no \"request\" handler");
			return { sources: declared };
		},
		async call(payload, timeoutMs) {
			const list = handlers.get(EVENT_NAMES.request) ?? [];
			if (list.length === 0) throw new Error("no script is loaded");
			let lastError = /* @__PURE__ */ new Error("the script returned nothing");
			for (const handler of list) try {
				const result = await callHandler(handler, payload, timeoutMs);
				if (result !== void 0 && result !== null) return clipResult(result);
			} catch (error) {
				lastError = error;
			}
			throw lastError;
		}
	};
};
//#endregion
//#region sources/lxmusic/main/sandbox/entry.ts
globalThis.__lxHost = installLxRuntime(globalThis);
//#endregion

//#region lxpro Android isolated runtimes
const __lxClipResult = (result) => {
	if (typeof result === "string") return result.slice(0, MAX_URL_CHARS);
	if (typeof result !== "object" || result === null) return null;
	const out = {};
	if (typeof result.url === "string") out.url = result.url.slice(0, MAX_URL_CHARS);
	for (const key of ["lyric", "tlyric", "rlyric", "lxlyric"]) {
		if (typeof result[key] === "string") out[key] = result[key].slice(0, MAX_LYRIC_CHARS);
	}
	return out;
};
const createIsolatedRuntime = (transport = pageTransport) => {
	const handlers = new Map();
	let declared = null;
	let inited = false;
	let failure = null;
	let wake = () => void 0;
	const callHandler = (handler, payload, timeoutMs) => new Promise((resolve, reject) => {
		let settled = false;
		const timer = setTimeout(() => settle(() => reject(new Error("the script did not answer in time"))), timeoutMs);
		const settle = (act) => { if (settled) return; settled = true; clearTimeout(timer); act(); };
		const fail = (error) => settle(() => reject(error instanceof Error ? error : new Error(String(error))));
		let returned;
		try {
			returned = handler(payload, (error, result) => error ? fail(error) : settle(() => resolve(result)));
		} catch (error) { fail(error); return; }
		if (returned && typeof returned.then === "function") returned.then((value) => {
			if (value !== void 0 && value !== null) settle(() => resolve(value));
		}, fail);
		else if (returned !== void 0) settle(() => resolve(returned));
	});
	const lxObj = {
		version: "2.0.0",
		env: "desktop",
		EVENT_NAMES,
		currentScriptInfo: {},
		request: createLxRequest(transport),
		on: (event, handler) => {
			if (typeof handler === "function") {
				const list = handlers.get(String(event)) ?? [];
				list.push(handler);
				handlers.set(String(event), list);
			}
			return Promise.resolve();
		},
		send: (event, data) => {
			if (event === EVENT_NAMES.inited) {
				declared = data && data.sources ? data.sources : null;
				inited = true;
				wake();
			}
			return Promise.resolve();
		},
		utils: lxUtils
	};
	const scopeProxy = new Proxy(globalThis, {
		get(target, prop, receiver) {
			if (prop === "lx") return lxObj;
			if (prop === "globalThis" || prop === "self" || prop === "window") return scopeProxy;
			return Reflect.get(target, prop, receiver);
		},
		set(target, prop, value) {
			if (prop === "lx") return true;
			target[prop] = value;
			return true;
		},
		has(target, prop) { return prop === "lx" || prop in target; }
	});
	return {
		async load(script, info, timeoutMs) {
			handlers.clear();
			declared = null; inited = false; failure = null; wake = () => void 0;
			lxObj.currentScriptInfo = { ...(info || {}), rawScript: script };
			lxObj.env = "desktop";
			const ready = new Promise((resolve) => { wake = resolve; });
			try {
				const fn = new Function("lx", "globalThis", `"use strict";\n${script}\n`);
				const returned = fn.call(scopeProxy, lxObj, scopeProxy);
				if (returned && typeof returned.then === "function") returned.then(void 0, (error) => {
					failure ??= error instanceof Error ? error.message : String(error);
					wake();
				});
			} catch (error) {
				throw new Error(`the script threw: ${error instanceof Error ? error.message : String(error)}`, { cause: error });
			}
			await Promise.race([ready, new Promise((resolve) => { setTimeout(resolve, timeoutMs); })]);
			if (!inited) throw new Error(failure ? `the script failed: ${failure}` : 'the script did not send "inited"');
			if (!handlers.get(EVENT_NAMES.request)?.length) throw new Error('the script registered no "request" handler');
			return { sources: declared };
		},
		async call(payload, timeoutMs) {
			const list = handlers.get(EVENT_NAMES.request) ?? [];
			if (list.length === 0) throw new Error("no script is loaded");
			let lastError = new Error("the script returned nothing");
			for (const handler of list) try {
				const result = await callHandler(handler, payload, timeoutMs);
				if (result !== void 0 && result !== null) return __lxClipResult(result);
			} catch (error) { lastError = error; }
			throw lastError;
		}
	};
};
//#endregion
