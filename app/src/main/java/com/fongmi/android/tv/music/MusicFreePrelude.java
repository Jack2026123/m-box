package com.fongmi.android.tv.music;

/**
 * MusicFree 插件宿主的 JS 兼容层。
 * QuickJS 里没有 WebCrypto/Node Buffer/atob，因此这里用纯 JS 实现 crypto-js 的对象形状
 * （WordArray、enc 编码器、MD5/SHA256/Hmac/AES、mode/pad）与 axios/qs/big-integer/dayjs 的调用形状；
 * 真正的字节运算（MD5/AES/大整数/HTTP）委托给 Java 原语 __fuzi_*（见 MusicFreeHost），
 * 这样插件代码无需任何改动即可运行，且字节逻辑可单测。
 * 注意：axios 在这里是同步返回（而非 Promise）；插件里 await 一个非 Promise 值会直接得到该值，语义等价。
 */
public class MusicFreePrelude {

    public static final String CODE = """
            // ---------- 通用 ----------
            globalThis.__fuzi_json = function (v) {
                try { return JSON.stringify(v); } catch (e) { return ""; }
            };
            if (typeof __importDefault === "undefined") {
                globalThis.__importDefault = function (mod) {
                    return (mod && mod.__esModule) ? mod : { "default": mod };
                };
            }
            if (typeof __importStar === "undefined") {
                globalThis.__importStar = function (mod) {
                    if (mod && mod.__esModule) return mod;
                    var result = {};
                    for (var k in mod) result[k] = mod[k];
                    result["default"] = mod;
                    return result;
                };
            }

            // ---------- UTF-8 / Base64（QuickJS 无内置实现，纯 JS 版） ----------
            function __fuzi_utf8Encode(str) {
                var bytes = [];
                for (var i = 0; i < str.length; i++) {
                    var code = str.charCodeAt(i);
                    if (code < 128) {
                        bytes.push(code);
                    } else if (code < 2048) {
                        bytes.push(192 | (code >> 6), 128 | (code & 63));
                    } else if (code >= 55296 && code <= 56319 && i + 1 < str.length) {
                        var next = str.charCodeAt(i + 1);
                        if (next >= 56320 && next <= 57343) {
                            var cp = ((code - 55296) << 10) + (next - 56320) + 65536;
                            bytes.push(240 | (cp >> 18), 128 | ((cp >> 12) & 63), 128 | ((cp >> 6) & 63), 128 | (cp & 63));
                            i++;
                        } else {
                            bytes.push(239, 191, 189);
                        }
                    } else {
                        bytes.push(224 | (code >> 12), 128 | ((code >> 6) & 63), 128 | (code & 63));
                    }
                }
                return bytes;
            }
            function __fuzi_utf8Decode(bytes) {
                var out = "";
                for (var i = 0; i < bytes.length;) {
                    var b = bytes[i++];
                    if (b < 128) {
                        out += String.fromCharCode(b);
                    } else if ((b & 224) === 192 && i < bytes.length) {
                        out += String.fromCharCode(((b & 31) << 6) | (bytes[i++] & 63));
                    } else if ((b & 240) === 224 && i + 1 < bytes.length) {
                        out += String.fromCharCode(((b & 15) << 12) | ((bytes[i] & 63) << 6) | (bytes[i + 1] & 63));
                        i += 2;
                    } else if ((b & 248) === 240 && i + 2 < bytes.length) {
                        var cp = ((b & 7) << 18) | ((bytes[i] & 63) << 12) | ((bytes[i + 1] & 63) << 6) | (bytes[i + 2] & 63);
                        cp -= 65536;
                        out += String.fromCharCode(55296 + (cp >> 10), 56320 + (cp & 1023));
                        i += 3;
                    } else {
                        out += "�";
                    }
                }
                return out;
            }
            var __fuzi_b64chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
            function __fuzi_b64Encode(bytes) {
                var out = "";
                for (var i = 0; i < bytes.length; i += 3) {
                    var b0 = bytes[i], b1 = i + 1 < bytes.length ? bytes[i + 1] : 0, b2 = i + 2 < bytes.length ? bytes[i + 2] : 0;
                    out += __fuzi_b64chars[b0 >> 2] + __fuzi_b64chars[((b0 & 3) << 4) | (b1 >> 4)];
                    out += i + 1 < bytes.length ? __fuzi_b64chars[((b1 & 15) << 2) | (b2 >> 6)] : "=";
                    out += i + 2 < bytes.length ? __fuzi_b64chars[b2 & 63] : "=";
                }
                return out;
            }
            function __fuzi_b64Decode(str) {
                var clean = "";
                for (var i = 0; i < str.length; i++) {
                    var c = str[i];
                    if (__fuzi_b64chars.indexOf(c) >= 0) clean += c;
                }
                var bytes = [];
                for (var j = 0; j + 1 < clean.length; j += 4) {
                    var n0 = __fuzi_b64chars.indexOf(clean[j]), n1 = __fuzi_b64chars.indexOf(clean[j + 1]);
                    var n2 = j + 2 < clean.length ? __fuzi_b64chars.indexOf(clean[j + 2]) : 0;
                    var n3 = j + 3 < clean.length ? __fuzi_b64chars.indexOf(clean[j + 3]) : 0;
                    bytes.push((n0 << 2) | (n1 >> 4));
                    if (j + 2 < clean.length && clean[j + 2] !== undefined) bytes.push(((n1 & 15) << 4) | (n2 >> 2));
                    if (j + 3 < clean.length && clean[j + 3] !== undefined) bytes.push(((n2 & 3) << 6) | n3);
                }
                return bytes;
            }
            function __fuzi_hexEncode(bytes) {
                var hex = "0123456789abcdef", out = "";
                for (var i = 0; i < bytes.length; i++) out += hex[bytes[i] >> 4] + hex[bytes[i] & 15];
                return out;
            }
            function __fuzi_hexDecode(hex) {
                var bytes = [];
                for (var i = 0; i + 1 < hex.length; i += 2) bytes.push(parseInt(hex.substr(i, 2), 16));
                return bytes;
            }

            // ---------- WordArray ----------
            function __fuzi_wordArray(words, sigBytes) {
                var wa = { words: words || [], sigBytes: sigBytes || 0 };
                wa.toString = function (encoder) {
                    var enc = encoder || CryptoJS.enc.Hex;
                    return enc.stringify(wa);
                };
                wa.clone = function () {
                    var wordsCopy = [];
                    for (var i = 0; i < wa.words.length; i++) wordsCopy.push(wa.words[i]);
                    return __fuzi_wordArray(wordsCopy, wa.sigBytes);
                };
                wa.concat = function (other) {
                    var bytes = __fuzi_bytesOf(wa).concat(__fuzi_bytesOf(other));
                    var merged = __fuzi_wordArrayFromBytes(bytes);
                    wa.words = merged.words;
                    wa.sigBytes = merged.sigBytes;
                    return wa;
                };
                return wa;
            }
            function __fuzi_bytesOf(wa) {
                var bytes = [];
                for (var i = 0; i < wa.sigBytes; i++) {
                    bytes.push((wa.words[i >>> 2] >>> (24 - (i % 4) * 8)) & 255);
                }
                return bytes;
            }
            function __fuzi_wordArrayFromBytes(bytes) {
                var words = [];
                for (var i = 0; i < bytes.length; i++) {
                    words[i >>> 2] = (words[i >>> 2] || 0) | (bytes[i] << (24 - (i % 4) * 8));
                }
                return __fuzi_wordArray(words, bytes.length);
            }
            function __fuzi_toBytes(data) {
                if (typeof data === "string") return __fuzi_utf8Encode(data);
                if (data && data.words !== undefined) return __fuzi_bytesOf(data);
                return __fuzi_utf8Encode(String(data));
            }
            function __fuzi_evp(passwordBytes, keyLen, ivLen, saltBytes) {
                var derived = [], prev = [];
                while (derived.length < keyLen + ivLen) {
                    var input = prev.concat(passwordBytes).concat(saltBytes);
                    var hashHex = __fuzi_md5(__fuzi_hexEncode(input));
                    prev = __fuzi_hexDecode(hashHex);
                    derived = derived.concat(prev);
                }
                return { key: derived.slice(0, keyLen), iv: derived.slice(keyLen, keyLen + ivLen) };
            }

            // ---------- CryptoJS ----------
            globalThis.CryptoJS = {};
            CryptoJS.enc = {
                Utf8: {
                    parse: function (str) { return __fuzi_wordArrayFromBytes(__fuzi_utf8Encode(str)); },
                    stringify: function (wa) { return __fuzi_utf8Decode(__fuzi_bytesOf(wa)); }
                },
                Hex: {
                    parse: function (hex) { return __fuzi_wordArrayFromBytes(__fuzi_hexDecode(hex)); },
                    stringify: function (wa) { return __fuzi_hexEncode(__fuzi_bytesOf(wa)); }
                },
                Base64: {
                    parse: function (b64) { return __fuzi_wordArrayFromBytes(__fuzi_b64Decode(b64)); },
                    stringify: function (wa) { return __fuzi_b64Encode(__fuzi_bytesOf(wa)); }
                },
                Latin1: {
                    parse: function (str) {
                        var bytes = [];
                        for (var i = 0; i < str.length; i++) bytes.push(str.charCodeAt(i) & 255);
                        return __fuzi_wordArrayFromBytes(bytes);
                    },
                    stringify: function (wa) {
                        var bytes = __fuzi_bytesOf(wa), out = "";
                        for (var i = 0; i < bytes.length; i++) out += String.fromCharCode(bytes[i]);
                        return out;
                    }
                }
            };
            CryptoJS.lib = { WordArray: { create: function (words, sigBytes) { return __fuzi_wordArray(words, sigBytes); } } };
            CryptoJS.MD5 = function (data) { return CryptoJS.enc.Hex.parse(__fuzi_md5(__fuzi_hexEncode(__fuzi_toBytes(data)))); };
            CryptoJS.SHA256 = function (data) { return CryptoJS.enc.Hex.parse(__fuzi_sha256(__fuzi_hexEncode(__fuzi_toBytes(data)))); };
            CryptoJS.HmacSHA256 = function (message, key) {
                return CryptoJS.enc.Hex.parse(__fuzi_hmac(__fuzi_hexEncode(__fuzi_toBytes(key)), __fuzi_hexEncode(__fuzi_toBytes(message))));
            };
            CryptoJS.mode = { ECB: { __fuzi: "ECB" }, CBC: { __fuzi: "CBC" } };
            CryptoJS.pad = { Pkcs7: { __fuzi: "Pkcs7" }, NoPadding: { __fuzi: "NoPadding" }, ZeroPadding: { __fuzi: "ZeroPadding" } };
            CryptoJS.AES = {
                encrypt: function (message, key, cfg) {
                    cfg = cfg || {};
                    var mode = (cfg.mode && cfg.mode.__fuzi) || "ECB";
                    var padding = (cfg.padding && cfg.padding.__fuzi) || "Pkcs7";
                    var dataBytes = __fuzi_toBytes(message);
                    var keyHex, ivHex = "", saltHex = "";
                    if (typeof key === "string") {
                        saltHex = __fuzi_random(8);
                        var derived = __fuzi_evp(__fuzi_utf8Encode(key), 32, 16, __fuzi_hexDecode(saltHex));
                        keyHex = __fuzi_hexEncode(derived.key);
                        ivHex = __fuzi_hexEncode(derived.iv);
                    } else {
                        keyHex = __fuzi_hexEncode(__fuzi_toBytes(key));
                        if (cfg.iv) ivHex = __fuzi_hexEncode(__fuzi_toBytes(cfg.iv));
                        else if (mode === "CBC") ivHex = __fuzi_hexEncode([0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]);
                    }
                    var dataHex = __fuzi_hexEncode(dataBytes);
                    if (padding === "ZeroPadding") {
                        var padLen = (16 - (dataBytes.length % 16)) % 16;
                        for (var p = 0; p < padLen; p++) dataBytes.push(0);
                        dataHex = __fuzi_hexEncode(dataBytes);
                        padding = "NoPadding";
                    }
                    var cipherHex = __fuzi_aes(mode, "enc", keyHex, ivHex, dataHex, padding);
                    var cipherBytes = __fuzi_hexDecode(cipherHex);
                    var saltBytes = saltHex ? __fuzi_hexDecode(saltHex) : null;
                    var params = { ciphertext: __fuzi_wordArrayFromBytes(cipherBytes), salt: saltBytes ? __fuzi_wordArrayFromBytes(saltBytes) : undefined };
                    params.toString = function (encoder) {
                        if (encoder === CryptoJS.enc.Hex) return cipherHex;
                        if (saltBytes) {
                            var full = [83, 97, 108, 116, 101, 100, 95, 95].concat(saltBytes).concat(cipherBytes);
                            return __fuzi_b64Encode(full);
                        }
                        return __fuzi_b64Encode(cipherBytes);
                    };
                    return params;
                },
                decrypt: function (ciphertext, key, cfg) {
                    cfg = cfg || {};
                    var mode = (cfg.mode && cfg.mode.__fuzi) || "ECB";
                    var padding = (cfg.padding && cfg.padding.__fuzi) || "Pkcs7";
                    var cipherBytes, saltBytes = null;
                    if (typeof ciphertext === "string") {
                        var raw = __fuzi_b64Decode(ciphertext);
                        if (raw.length > 16 && raw[0] === 83 && raw[1] === 97 && raw[2] === 108 && raw[3] === 116) {
                            saltBytes = raw.slice(8, 16);
                            cipherBytes = raw.slice(16);
                        } else {
                            cipherBytes = raw;
                        }
                    } else if (ciphertext && ciphertext.ciphertext) {
                        cipherBytes = __fuzi_bytesOf(ciphertext.ciphertext);
                        if (ciphertext.salt) saltBytes = __fuzi_bytesOf(ciphertext.salt);
                    } else {
                        cipherBytes = __fuzi_toBytes(ciphertext);
                    }
                    var keyHex, ivHex = "";
                    if (typeof key === "string") {
                        var derived = __fuzi_evp(__fuzi_utf8Encode(key), 32, 16, saltBytes || []);
                        keyHex = __fuzi_hexEncode(derived.key);
                        ivHex = __fuzi_hexEncode(derived.iv);
                    } else {
                        keyHex = __fuzi_hexEncode(__fuzi_toBytes(key));
                        if (cfg.iv) ivHex = __fuzi_hexEncode(__fuzi_toBytes(cfg.iv));
                        else if (mode === "CBC") ivHex = __fuzi_hexEncode([0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]);
                    }
                    var plainHex = __fuzi_aes(mode, "dec", keyHex, ivHex, __fuzi_hexEncode(cipherBytes), padding === "ZeroPadding" ? "NoPadding" : padding);
                    var plainBytes = __fuzi_hexDecode(plainHex);
                    if (padding === "ZeroPadding") {
                        while (plainBytes.length > 0 && plainBytes[plainBytes.length - 1] === 0) plainBytes.pop();
                    }
                    return __fuzi_wordArrayFromBytes(plainBytes);
                }
            };

            // ---------- axios（同步版；插件 await 非 Promise 值直接得到结果） ----------
            function __fuzi_hexToBytes(hex) {
                var bytes = new Uint8Array(Math.floor((hex || "").length / 2));
                for (var i = 0; i < bytes.length; i++) bytes[i] = parseInt(hex.substring(i * 2, i * 2 + 2), 16);
                return bytes;
            }
            function __fuzi_axios(config) {
                config = config || {};
                var url = config.url || "";
                if (config.params) {
                    var query = __fuzi_qs.stringify(config.params);
                    if (query) url += (url.indexOf("?") >= 0 ? "&" : "?") + query;
                }
                var headers = {};
                if (config.headers) {
                    for (var h in config.headers) headers[h] = config.headers[h];
                }
                var data = config.data;
                if (data !== undefined && data !== null && typeof data === "object") {
                    data = JSON.stringify(data);
                    if (!headers["Content-Type"] && !headers["content-type"]) headers["Content-Type"] = "application/json";
                } else if (data !== undefined && data !== null && (config.method || "get").toLowerCase() !== "get") {
                    // axios 默认：POST 等方法的字符串体按表单发；网易 EAPI 靠它解析 params，缺了会回 200 空体
                    if (!headers["Content-Type"] && !headers["content-type"]) headers["Content-Type"] = "application/x-www-form-urlencoded";
                }
                var req = { url: url, method: (config.method || "get").toLowerCase(), headers: headers, data: data === undefined || data === null ? "" : String(data) };
                var res = JSON.parse(__fuzi_http(JSON.stringify(req)));
                if (!res || res.status === 0) throw new Error((res && res.error) || "network error");
                var parsed = res.dataString;
                try { parsed = JSON.parse(res.dataString); } catch (e) { parsed = res.dataString; }
                // 升级版75：responseType:'arraybuffer' 须返回 Uint8Array——插件靠它探音频魔数
                // （5sing probeUrl 读 bytes[0..3] 判 ID3/flac/OggS/mp3 帧同步）；字符串 data
                // 上 instanceof 恒为 false，魔数恒空。宿主 http 另附 dataHex 无损传字节。
                var responseType = (config.responseType || "").toLowerCase();
                if (responseType === "arraybuffer" || responseType === "blob") {
                    if (res.dataHex) {
                        parsed = __fuzi_hexToBytes(res.dataHex);
                    } else {
                        var s = res.dataString || "";
                        var b = new Uint8Array(s.length);
                        for (var i = 0; i < s.length; i++) b[i] = s.charCodeAt(i) & 0xff;
                        parsed = b;
                    }
                }
                var response = { data: parsed, status: res.status, statusText: "", headers: res.headers || {}, config: config };
                // 升级版75：同步 axios 的返回须同时是 thenable——真 axios 返回 Promise，
                // 插件里既有 await axios.get(...) 也有 axios.get(...).then(...) 两种写法
                // （5sing 取链走后者，普通对象无 .then 会直接抛错）；await 非 Promise 值
                // 本就等价，补上 then/catch/finally 后两种写法都通，JSON.stringify 会跳过函数属性。
                // 注意：then 必须把纯对象副本（不带 then/catch/finally）交给回调并以其 resolve，
                // 否则 Promise.resolve(自身 thenable) 会反复同化自身造成死循环。
                var plainResponse = function () {
                    return { data: response.data, status: response.status, statusText: response.statusText, headers: response.headers, config: response.config };
                };
                response.then = function (onFulfilled, onRejected) {
                    try {
                        var value = onFulfilled ? onFulfilled(plainResponse()) : plainResponse();
                        return Promise.resolve(value);
                    } catch (e) {
                        return Promise.reject(e);
                    }
                };
                response.catch = function (onRejected) { return Promise.resolve(plainResponse()); };
                response.finally = function (onFinally) {
                    try { if (onFinally) onFinally(); } catch (e) { return Promise.reject(e); }
                    return Promise.resolve(plainResponse());
                };
                return response;
            }
            __fuzi_axios.get = function (url, cfg) {
                var merged = { url: url, method: "get" };
                if (cfg) for (var k in cfg) merged[k] = cfg[k];
                return __fuzi_axios(merged);
            };
            __fuzi_axios.post = function (url, data, cfg) {
                var merged = { url: url, method: "post", data: data };
                if (cfg) for (var k in cfg) merged[k] = cfg[k];
                return __fuzi_axios(merged);
            };
            __fuzi_axios.put = function (url, data, cfg) {
                var merged = { url: url, method: "put", data: data };
                if (cfg) for (var k in cfg) merged[k] = cfg[k];
                return __fuzi_axios(merged);
            };
            __fuzi_axios.delete = function (url, cfg) {
                var merged = { url: url, method: "delete" };
                if (cfg) for (var k in cfg) merged[k] = cfg[k];
                return __fuzi_axios(merged);
            };
            __fuzi_axios.defaults = { headers: {} };
            __fuzi_axios.create = function () { return __fuzi_axios; };
            __fuzi_axios["default"] = __fuzi_axios;
            globalThis.__fuzi_axios = __fuzi_axios;

            // ---------- qs ----------
            globalThis.__fuzi_qs = {
                stringify: function (obj) {
                    if (!obj) return "";
                    var parts = [];
                    for (var k in obj) {
                        var v = obj[k];
                        if (v === undefined || v === null) continue;
                        if (v instanceof Array) {
                            for (var i = 0; i < v.length; i++) parts.push(encodeURIComponent(k) + "=" + encodeURIComponent(String(v[i])));
                        } else {
                            parts.push(encodeURIComponent(k) + "=" + encodeURIComponent(String(v)));
                        }
                    }
                    return parts.join("&");
                },
                parse: function (str) {
                    var out = {};
                    if (!str) return out;
                    var pairs = str.split("&");
                    for (var i = 0; i < pairs.length; i++) {
                        var kv = pairs[i].split("=");
                        if (kv.length === 2) out[decodeURIComponent(kv[0])] = decodeURIComponent(kv[1]);
                    }
                    return out;
                }
            };

            // ---------- big-integer ----------
            function __fuzi_unwrap(v) {
                if (v && v.__v !== undefined) return v.__v;
                return String(v);
            }
            globalThis.__fuzi_biginteger = function (value, base) {
                var dec = __fuzi_bigint("from", String(value), "", "", base || 10);
                var obj = { __v: dec };
                obj.toString = function (radix) { return __fuzi_bigint("to", obj.__v, "", "", radix || 10); };
                obj.modPow = function (exp, mod) {
                    return __fuzi_biginteger(__fuzi_bigint("modPow", obj.__v, __fuzi_unwrap(exp), __fuzi_unwrap(mod), 10), 10);
                };
                obj.add = function (other) { return __fuzi_biginteger(__fuzi_bigint("add", obj.__v, __fuzi_unwrap(other), "", 10), 10); };
                obj.subtract = function (other) { return __fuzi_biginteger(__fuzi_bigint("sub", obj.__v, __fuzi_unwrap(other), "", 10), 10); };
                obj.multiply = function (other) { return __fuzi_biginteger(__fuzi_bigint("mul", obj.__v, __fuzi_unwrap(other), "", 10), 10); };
                obj.pow = function (exp) { return __fuzi_biginteger(__fuzi_bigint("pow", obj.__v, __fuzi_unwrap(exp), "", 10), 10); };
                obj.isZero = function () { return obj.__v === "0"; };
                return obj;
            };

            // ---------- dayjs（仅 unix + format，覆盖插件常用格式） ----------
            function __fuzi_dayjsObj(date) {
                return {
                    format: function (fmt) {
                        var pad = function (n) { return n < 10 ? "0" + n : String(n); };
                        return fmt.replace("YYYY", String(date.getFullYear()))
                            .replace("MM", pad(date.getMonth() + 1))
                            .replace("DD", pad(date.getDate()))
                            .replace("HH", pad(date.getHours()))
                            .replace("mm", pad(date.getMinutes()))
                            .replace("ss", pad(date.getSeconds()));
                    }
                };
            }
            globalThis.__fuzi_dayjs = function (input) {
                if (input === undefined) return __fuzi_dayjsObj(new Date());
                if (typeof input === "number") return __fuzi_dayjsObj(new Date(input));
                return __fuzi_dayjsObj(new Date(input));
            };
            globalThis.__fuzi_dayjs.unix = function (ts) { return __fuzi_dayjsObj(new Date(ts * 1000)); };
            globalThis.__fuzi_dayjs.extend = function () { };

            // ---------- he（HTML 实体编解码；字节逻辑在 Java 的 MusicHe，可单测） ----------
            globalThis.__fuzi_he = {
                decode: function (s) { return __fuzi_he_decode(s == null ? "" : String(s)); },
                encode: function (s) { return __fuzi_he_encode(s == null ? "" : String(s)); },
                escape: function (s) { return __fuzi_he_encode(s == null ? "" : String(s)); }
            };

            // ---------- cheerio 子集（load + 选择器 + find/text/attr/each/map/get/length/索引/包装） ----------
            // 匹配与解析在 Java 的 MusicCheerio（可单测）；这里只做包装层转发。
            // 注意：元素以数字 id 表示；$(数字) 即包装单个元素，$(包装) 原样复用其 id 列表。
            globalThis.__fuzi_cheerio = {
                load: function (html) {
                    var docId = String(__fuzi_cheerio_parse(html == null ? "" : String(html)));
                    function wrap(ids) {
                        var w = { __fuzi_ids: ids, length: ids.length };
                        for (var i = 0; i < ids.length; i++) w[i] = ids[i];
                        w.find = function (sel) {
                            var found = JSON.parse(__fuzi_cheerio_select(docId, JSON.stringify(w.__fuzi_ids), sel));
                            return wrap(found);
                        };
                        w.text = function () {
                            var out = "";
                            for (var i = 0; i < w.__fuzi_ids.length; i++) out += __fuzi_cheerio_text(docId, String(w.__fuzi_ids[i]));
                            return out;
                        };
                        w.attr = function (name) {
                            if (w.__fuzi_ids.length === 0) return undefined;
                            var v = __fuzi_cheerio_attr(docId, String(w.__fuzi_ids[0]), name);
                            return v === null ? undefined : v;
                        };
                        w.each = function (fn) {
                            for (var i = 0; i < w.__fuzi_ids.length; i++) fn.call(w.__fuzi_ids[i], i, w.__fuzi_ids[i]);
                            return w;
                        };
                        w.map = function (fn) {
                            var vals = [];
                            for (var i = 0; i < w.__fuzi_ids.length; i++) vals.push(fn.call(w.__fuzi_ids[i], i, w.__fuzi_ids[i]));
                            var m = { length: vals.length, get: function (idx) { return idx === undefined ? vals : vals[idx]; } };
                            for (var j = 0; j < vals.length; j++) m[j] = vals[j];
                            return m;
                        };
                        w.get = function (idx) {
                            if (idx === undefined) return w.__fuzi_ids.slice();
                            return w.__fuzi_ids[idx];
                        };
                        w.first = function () { return wrap(w.__fuzi_ids.length ? [w.__fuzi_ids[0]] : []); };
                        w.last = function () { return wrap(w.__fuzi_ids.length ? [w.__fuzi_ids[w.__fuzi_ids.length - 1]] : []); };
                        w.eq = function (idx) {
                            var id = idx < 0 ? w.__fuzi_ids[w.__fuzi_ids.length + idx] : w.__fuzi_ids[idx];
                            return wrap(id === undefined ? [] : [id]);
                        };
                        return w;
                    }
                    function $(sel) {
                        var ids;
                        if (typeof sel === "string") {
                            ids = JSON.parse(__fuzi_cheerio_select(docId, "[-1]", sel));
                        } else if (typeof sel === "number") {
                            ids = [sel];
                        } else if (sel instanceof Number) {
                            // each/map 回调里的 $(this)：非严格模式下数字 this 会被装箱成 Number 对象
                            ids = [sel.valueOf()];
                        } else if (sel && sel.__fuzi_ids) {
                            ids = sel.__fuzi_ids.slice();
                        } else {
                            ids = [];
                        }
                        return wrap(ids);
                    }
                    return $;
                }
            };

            // ---------- env（v1：用户变量为空；VIP/cookie 类内容可能因此不可用，见说明文档） ----------
            globalThis.__fuzi_env = {
                getUserVariables: function () { return {}; }
            };
            """;

    private MusicFreePrelude() {
    }
}
