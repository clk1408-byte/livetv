#!/usr/bin/env python3
"""
Builds channels.json for the Live TV app.

1. Downloads the public playlists (iptv-org countries/news/languages + Free-TV).
2. Keeps channels from Canada, the US, the UK and France.
3. Tests each stream the way a browser would play it:
   playlist -> first quality level -> first video segment, each one requiring
   a CORS header so the app is allowed to read it.
4. Writes only the channels that pass (plus ones that look geo-blocked,
   which the app may still be able to play from Canada).

Runs nightly in GitHub Actions. Standard library only.
"""
import json, re, sys, time, urllib.request, urllib.error
from urllib.parse import urljoin
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone

IPTV = "https://iptv-org.github.io/iptv/"
SOURCES = [
    {"url": IPTV + "countries/ca.m3u", "country": "CA", "iptv": True},
    {"url": IPTV + "countries/us.m3u", "country": "US", "iptv": True},
    {"url": IPTV + "countries/uk.m3u", "country": "UK", "iptv": True},
    {"url": IPTV + "countries/fr.m3u", "country": "FR", "iptv": True},
    {"url": IPTV + "categories/news.m3u", "iptv": True},
    {"url": IPTV + "languages/eng.m3u", "lang": "en", "iptv": True},
    {"url": IPTV + "languages/fra.m3u", "lang": "fr", "iptv": True},
    {"url": "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8"},
]
ORIGIN = "https://clk1408-byte.github.io"
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"
TIMEOUT = 12
NEWS_RE = re.compile(r"news|info|actualit|\bcnn\b|bbc|cbc|ctv|sky news|france ?24|bfm|bloomberg|euronews|cpac|cp24|\blci\b|cnews|al jazeera|newsnation|livenow|reuters", re.I)


def fetch(url, limit=None):
    """GET like a browser page on our origin. Returns (status, headers, body_bytes)."""
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Origin": ORIGIN, "Accept": "*/*"})
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
            body = r.read(limit) if limit else r.read(2_000_000)
            return r.status, r.headers, body, r.geturl()
    except urllib.error.HTTPError as e:
        return e.code, e.headers, b"", url
    except Exception:
        return 0, {}, b"", url


def cors_ok(headers):
    v = (headers.get("Access-Control-Allow-Origin") or "").strip() if headers else ""
    return v == "*" or v.rstrip("/") == ORIGIN


def country_of(attrs, group, src):
    if src.get("country"):
        return src["country"]
    m = re.search(r"\.(ca|us|uk|fr)(@|$)", attrs.get("tvg-id", "").lower())
    if m:
        return m.group(1).upper()
    g = group.lower()
    if "canada" in g: return "CA"
    if re.search(r"usa|united states|america", g): return "US"
    if re.search(r"\buk\b|united kingdom|britain", g): return "UK"
    if "france" in g: return "FR"
    return "XX" if src.get("custom") else None


def stream_name(url):
    from urllib.parse import unquote
    f = unquote(url.split("?")[0].rstrip("/").split("/")[-1])
    f = re.sub(r"\.m3u8?$", "", f, flags=re.I)
    return re.sub(r"[-_]+", " ", f).strip().title() or "Stream"


def parse(text, src, channels, langs):
    # A link straight to one stream (not a list of channels) is one channel
    if re.search(r"#EXT-X-(TARGETDURATION|STREAM-INF|MEDIA-SEQUENCE)", text):
        if src.get("custom") and src["url"] not in channels:
            channels[src["url"]] = {"name": stream_name(src["url"]), "url": src["url"], "country": "XX",
                                    "group": "", "logo": "", "res": "", "iptv": False, "geo": False,
                                    "mine": src["url"]}
        return
    cur = None
    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        if line.startswith("#EXTINF"):
            attrs = {k.lower(): v for k, v in re.findall(r'([\w-]+)="([^"]*)"', line)}
            lq = line.rfind('"')
            name = line[line.find(",", lq if lq > 0 else 0) + 1:].strip()
            cur = {"attrs": attrs, "name": name, "restricted": False,
                   "geo": bool(re.search(r"Ⓖ|geo-?blocked", name, re.I))}
        elif line.startswith("#EXTVLCOPT") or line.startswith("#KODIPROP"):
            if cur: cur["restricted"] = True
        elif not line.startswith("#") and cur:
            url = line
            if src.get("lang"):
                langs.setdefault(url, set()).add(src["lang"])
            group = cur["attrs"].get("group-title", "")
            country = country_of(cur["attrs"], group, src)
            if country and url.startswith("https://") and not cur["restricted"]:
                res = re.search(r"\((\d{3,4}p)\)", cur["name"])
                clean = re.sub(r"\s*\[[^\]]*\]|\s*\(\d{3,4}p\)|\s*Ⓖ", "", cur["name"]).strip() or "Unnamed"
                ch = channels.get(url)
                if ch:
                    ch["geo"] = ch["geo"] or cur["geo"]
                    if src.get("custom") and not ch.get("mine"):
                        ch["mine"] = src["url"]
                    ch["iptv"] = ch["iptv"] or bool(src.get("iptv"))
                    ch["logo"] = ch["logo"] or cur["attrs"].get("tvg-logo", "")
                else:
                    channels[url] = {
                        "name": clean, "url": url, "country": country, "group": group,
                        "logo": cur["attrs"].get("tvg-logo", ""), "res": res.group(1) if res else "",
                        "iptv": bool(src.get("iptv")), "geo": cur["geo"],
                        "mine": src["url"] if src.get("custom") else None,
                    }
            cur = None


def first_uri(text, base):
    for line in text.splitlines():
        line = line.strip()
        if line and not line.startswith("#"):
            return urljoin(base, line)
    return None


def check(ch):
    """Returns 'ok', 'geo' (403/451 - may work from Canada) or 'dead'."""
    url = ch["url"]
    is_hls = re.search(r"\.m3u8?(\?|$)", url, re.I) is not None
    for _hop in range(3):  # master -> variant -> segment
        if url.startswith("http://"):
            return "dead"   # browsers block http pieces inside an https app
        status, headers, body, final = fetch(url, None if is_hls else 4096)
        if final.startswith("http://"):
            return "dead"
        if status in (401, 403, 451):
            return "geo"
        if status != 200:
            return "dead"
        if not cors_ok(headers):
            return "dead"
        if not is_hls:
            return "ok"
        text = body.decode("utf-8", "replace")
        if "#EXTM3U" not in text:
            return "dead"
        nxt = first_uri(text, final)
        if not nxt:
            return "dead"
        if "#EXT-X-STREAM-INF" in text or re.search(r"\.m3u8?(\?|$)", nxt, re.I):
            url = nxt           # go down to the quality-level playlist
            continue
        url, is_hls = nxt, False  # next hop fetches the first segment
    return "dead"


def my_playlists():
    try:
        with open("my-playlists.txt", encoding="utf-8") as f:
            return [l.strip() for l in f if l.strip() and not l.strip().startswith("#")]
    except FileNotFoundError:
        return []


def main():
    channels, langs = {}, {}
    mine = {u: {"u": u, "ok": False, "found": 0, "kept": 0} for u in my_playlists()}
    for src in SOURCES + [{"url": u, "custom": True} for u in mine]:
        status, _, body, _ = fetch(src["url"])
        if status != 200:
            print(f"! could not load {src['url']} ({status})", file=sys.stderr)
            continue
        before = sum(1 for c in channels.values() if c.get("mine") == src["url"])
        parse(body.decode("utf-8", "replace"), src, channels, langs)
        if src.get("custom"):
            mine[src["url"]]["ok"] = True
            mine[src["url"]]["found"] = sum(1 for c in channels.values() if c.get("mine") == src["url"]) - before
    print(f"{len(channels)} candidate channels")

    t0 = time.time()
    items = list(channels.values())
    with ThreadPoolExecutor(max_workers=48) as pool:
        results = list(pool.map(check, items))
    print(f"checked in {time.time() - t0:.0f}s")

    # Second chance: streams often hiccup for a moment. Re-test failures after a pause.
    retry = [i for i, r in enumerate(results) if r == "dead"]
    if retry:
        time.sleep(45)
        with ThreadPoolExecutor(max_workers=16) as pool:
            for i, r in zip(retry, pool.map(check, [items[i] for i in retry])):
                results[i] = r
        print(f"re-tested {len(retry)} failures, {sum(results[i] != 'dead' for i in retry)} recovered")

    # A channel is only removed after failing on 3 separate runs in a row.
    STRIKES_OUT = 3
    try:
        strikes = json.load(open("strikes.json"))
    except Exception:
        strikes = {}
    try:
        prev = {c["u"]: c for c in json.load(open("channels.json"))["channels"]}
    except Exception:
        prev = {}
    new_strikes = {}

    out = []
    counts = {"ok": 0, "geo": 0, "dead": 0, "on_probation": 0}
    for ch, r in zip(items, results):
        if r == "dead" and ch["geo"]:
            r = "geo"   # labelled geo-blocked by iptv-org; refusing a US server is expected
        if r == "dead":
            n = strikes.get(ch["url"], 0) + 1
            if ch["url"] in prev and n < STRIKES_OUT:
                new_strikes[ch["url"]] = n          # worked before: keep it for now
                counts["on_probation"] += 1
                r = "geo" if prev[ch["url"]].get("geo") else "ok"
            else:
                if ch["url"] in prev:
                    new_strikes[ch["url"]] = n
                counts["dead"] += 1
                continue
        else:
            counts[r] += 1
        ls = langs.get(ch["url"], set())
        lang = "en" if "en" in ls else "fr" if "fr" in ls else ("other" if ch["iptv"] else "?")
        out.append({
            "n": ch["name"], "u": ch["url"], "c": ch["country"], "g": ch["group"],
            "l": ch["logo"], "r": ch["res"], "lang": lang,
            "news": bool(re.search(r"news|info|actualit", ch["group"], re.I) or NEWS_RE.search(ch["name"])),
            **({"geo": 1} if (r == "geo" or ch["geo"]) else {}),
            **({"mine": ch["mine"]} if ch.get("mine") else {}),
        })
        if ch.get("mine") in mine:
            mine[ch["mine"]]["kept"] += 1
    out.sort(key=lambda c: c["n"].lower())
    print(counts)
    with open("strikes.json", "w", encoding="utf-8") as f:
        json.dump(new_strikes, f, separators=(",", ":"), sort_keys=True)
    with open("channels.json", "w", encoding="utf-8") as f:
        json.dump({"checked": datetime.now(timezone.utc).isoformat(timespec="minutes"),
                   "counts": counts, "playlists": list(mine.values()), "channels": out}, f, ensure_ascii=False, separators=(",", ":"))


def debug(urls):
    """Print every hop the way the checker sees it (used to investigate failures)."""
    for url in urls:
        print("=" * 60, "\n", url)
        is_hls = True
        for hop in range(3):
            status, headers, body, final = fetch(url, None if is_hls else 4096)
            acao = headers.get("Access-Control-Allow-Origin") if headers else None
            ctype = headers.get("Content-Type") if headers else None
            print(f"  hop{hop} {status} final={final} acao={acao!r} type={ctype!r} bytes={len(body)}")
            text = body.decode("utf-8", "replace")
            print("   ", " | ".join(text.splitlines()[:8])[:400])
            if not is_hls or status != 200:
                break
            nxt = first_uri(text, final)
            if not nxt:
                break
            if not ("#EXT-X-STREAM-INF" in text or re.search(r"\.m3u8?(\?|$)", nxt, re.I)):
                is_hls = False
            url = nxt



if __name__ == "__main__":
    if len(sys.argv) > 2 and sys.argv[1] == "--debug":
        debug(sys.argv[2:])
    else:
        main()
