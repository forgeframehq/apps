# -*- coding: utf-8 -*-
"""Live TV - playlist storage, M3U / XMLTV parsing and Xtream Codes client.

No Kodi imports in this file so it can be tested on its own.
"""
import base64
import calendar
import gzip
import hashlib
import json
import os
import re
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

USER_AGENT = "Mozilla/5.0 (Linux; Android) LiveTV/1.0"

G_SEARCH = "__search"
G_FAV = "__fav"
G_RECENT = "__recent"
G_ALL = "__all"
UNGROUPED = "Other"

LIVE, VOD, SERIES = "live", "vod", "series"
SECTIONS = (LIVE, VOD, SERIES)
SECTION_TITLES = {LIVE: "Live TV", VOD: "Movies", SERIES: "Series"}


class LiveTVError(Exception):
    """An error with a message that is safe to show to the user."""


def _open(url, timeout):
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept-Encoding": "gzip"})
    try:
        return urllib.request.urlopen(req, timeout=timeout)
    except urllib.error.HTTPError as exc:
        raise LiveTVError("The server answered with error %s." % exc.code)
    except urllib.error.URLError as exc:
        raise LiveTVError("Could not reach the server (%s)." % getattr(exc, "reason", exc))
    except (OSError, ValueError) as exc:
        raise LiveTVError("Could not reach the server (%s)." % exc)


def http_get(url, timeout=30):
    try:
        with _open(url, timeout) as resp:
            raw = resp.read()
    except LiveTVError:
        raise
    except (OSError, ValueError) as exc:
        raise LiveTVError("The connection was interrupted (%s)." % exc)
    if raw[:2] == b"\x1f\x8b":
        try:
            raw = gzip.decompress(raw)
        except (OSError, EOFError):
            pass
    return raw


def http_download(url, path, timeout=60, limit=400 * 1024 * 1024):
    """Stream a (possibly large) file to disk."""
    size = 0
    try:
        with _open(url, timeout) as resp, open(path, "wb") as out:
            while True:
                chunk = resp.read(256 * 1024)
                if not chunk:
                    break
                size += len(chunk)
                if size > limit:
                    raise LiveTVError("The guide file is too large.")
                out.write(chunk)
    except LiveTVError:
        raise
    except (OSError, ValueError) as exc:
        raise LiveTVError("The download was interrupted (%s)." % exc)
    return size


def _text(raw):
    for enc in ("utf-8-sig", "latin-1"):
        try:
            return raw.decode(enc)
        except UnicodeDecodeError:
            continue
    return raw.decode("utf-8", "replace")


# --------------------------------------------------------------------------- M3U
_ATTR = re.compile(r'([A-Za-z0-9_-]+)="([^"]*)"')


def parse_m3u(text):
    """Return (groups, channels, guide_url).

    groups: [{'id','name'}]   channels: [{'k','n','l','g','u','e'}]
    """
    groups, seen, channels = [], {}, []
    info = None
    guide = ""
    for line in text.splitlines():
        line = line.strip()
        if not line:
            continue
        if line.startswith("#EXTM3U"):
            attrs = dict((k.lower(), v) for k, v in _ATTR.findall(line))
            guide = (attrs.get("url-tvg") or attrs.get("x-tvg-url") or "").split(",")[0].strip()
        elif line.startswith("#EXTINF"):
            attrs = dict((k.lower(), v) for k, v in _ATTR.findall(line))
            rest = _ATTR.sub("", line)
            name = rest.split(",", 1)[1].strip() if "," in rest else ""
            info = {"n": name or attrs.get("tvg-name", "") or "Channel",
                    "l": attrs.get("tvg-logo", ""),
                    "g": attrs.get("group-title", "").strip(),
                    "e": attrs.get("tvg-id", "").strip() or attrs.get("tvg-name", "").strip()}
        elif line.startswith("#EXTGRP:"):
            if info is not None and not info["g"]:
                info["g"] = line[8:].strip()
        elif line.startswith("#"):
            continue
        else:
            if info is None:
                info = {"n": line.rsplit("/", 1)[-1] or "Channel", "l": "", "g": "", "e": ""}
            gname = info["g"] or UNGROUPED
            if gname not in seen:
                seen[gname] = "g%d" % len(groups)
                groups.append({"id": seen[gname], "name": gname})
            channels.append({"k": "m" + hashlib.md5(line.encode("utf-8", "replace")).hexdigest()[:12],
                             "n": info["n"], "l": info["l"], "g": seen[gname], "u": line, "e": info["e"]})
            info = None
    return groups, channels, guide


# --------------------------------------------------------------------------- XMLTV
def xmltv_time(value):
    """'20261129133000 +0100' -> unix time (0 if unreadable)."""
    match = re.match(r"^(\d{14})\s*([+-]\d{4})?", value or "")
    if not match:
        return 0
    try:
        stamp = calendar.timegm(time.strptime(match.group(1), "%Y%m%d%H%M%S"))
    except ValueError:
        return 0
    zone = match.group(2)
    if zone:
        offset = int(zone[1:3]) * 3600 + int(zone[3:5]) * 60
        stamp -= offset if zone[0] == "+" else -offset
    return stamp


def parse_xmltv(path, channels, now=None, hours=36):
    """Read an XMLTV file (plain or gzip) and return {channel key: [programmes]} for the given channels."""
    now = now or time.time()
    lo, hi = now - 3 * 3600, now + hours * 3600
    by_id, by_name = {}, {}
    for ch in channels:
        if ch.get("e"):
            by_id.setdefault(ch["e"].lower(), []).append(ch["k"])
        by_name.setdefault(ch["n"].strip().lower(), []).append(ch["k"])
    with open(path, "rb") as probe:
        gz = probe.read(2) == b"\x1f\x8b"
    handle = gzip.open(path, "rb") if gz else open(path, "rb")
    out, id_keys = {}, {}
    try:
        root = None
        cid, names = None, []
        for event, elem in ET.iterparse(handle, events=("start", "end")):
            if root is None:
                root = elem
            if event == "start":
                continue
            tag = elem.tag
            if tag == "display-name":
                if elem.text:
                    names.append(elem.text.strip().lower())
                continue
            if tag == "channel":
                cid = (elem.get("id") or "").strip()
                keys = list(by_id.get(cid.lower(), []))
                for name in names:
                    for key in by_name.get(name, []):
                        if key not in keys:
                            keys.append(key)
                if keys:
                    id_keys[cid] = keys
                names = []
                root.clear()
            elif tag == "programme":
                cid = (elem.get("channel") or "").strip()
                keys = id_keys.get(cid)
                if keys is None:
                    keys = id_keys[cid] = list(by_id.get(cid.lower(), []))
                if keys:
                    start, stop = xmltv_time(elem.get("start")), xmltv_time(elem.get("stop"))
                    if start and stop > lo and start < hi:
                        prog = {"title": (elem.findtext("title") or "").strip(),
                                "desc": (elem.findtext("desc") or "").strip()[:600],
                                "start": start, "stop": stop}
                        for key in keys:
                            out.setdefault(key, []).append(prog)
                names = []
                root.clear()
    except ET.ParseError:
        if not out:
            raise LiveTVError("The guide file could not be read.")
    finally:
        handle.close()
    for key in out:
        out[key].sort(key=lambda p: p["start"])
    return out


# --------------------------------------------------------------------------- Xtream Codes
def normalize_server(server):
    server = (server or "").strip()
    if not server:
        raise LiveTVError("The server address is empty.")
    if not re.match(r"^https?://", server, re.I):
        server = "http://" + server
    # people often paste the whole get.php / player_api.php link
    server = re.sub(r"/(get|player_api|xmltv)\.php.*$", "", server, flags=re.I)
    return server.rstrip("/")


def split_xtream_link(link):
    """If link is a full get.php/player_api.php URL, return (server, username, password), else None."""
    try:
        parts = urllib.parse.urlsplit(link.strip())
        query = urllib.parse.parse_qs(parts.query)
        if parts.scheme and "username" in query and "password" in query:
            return ("%s://%s" % (parts.scheme, parts.netloc), query["username"][0], query["password"][0])
    except ValueError:
        pass
    return None


def _b64(value):
    if not value:
        return ""
    try:
        return base64.b64decode(value + "=" * (-len(value) % 4)).decode("utf-8", "replace").strip()
    except (ValueError, TypeError):
        return str(value)


def _num(value):
    try:
        return int(float(value))
    except (TypeError, ValueError):
        return 0


class Xtream(object):
    _ACTIONS = {LIVE: ("get_live_categories", "get_live_streams"),
                VOD: ("get_vod_categories", "get_vod_streams"),
                SERIES: ("get_series_categories", "get_series")}
    _PREFIX = {LIVE: "x", VOD: "v", SERIES: "r"}

    def __init__(self, playlist):
        self.server = normalize_server(playlist.get("server"))
        self.username = playlist.get("username", "")
        self.password = playlist.get("password", "")

    def _api(self, action=None, **params):
        query = [("username", self.username), ("password", self.password)]
        if action:
            query.append(("action", action))
        query.extend(params.items())
        raw = http_get(self.server + "/player_api.php?" + urllib.parse.urlencode(query), timeout=60)
        try:
            return json.loads(_text(raw))
        except ValueError:
            raise LiveTVError("The server did not answer like an Xtream Codes server. Check the address.")

    def login(self):
        data = self._api()
        info = data.get("user_info") if isinstance(data, dict) else None
        if not info or str(info.get("auth")) != "1":
            raise LiveTVError("Login failed. Check the username and password.")
        status = str(info.get("status", ""))
        if status and status.lower() not in ("active", "trial"):
            raise LiveTVError("The account status is \"%s\"." % status)
        return info

    def load(self, section=LIVE):
        if section == LIVE:
            self.login()
        cat_action, list_action = self._ACTIONS[section]
        cats = self._api(cat_action)
        streams = self._api(list_action)
        if not isinstance(streams, list):
            raise LiveTVError("The server returned nothing for %s." % SECTION_TITLES[section])
        groups, known = [], set()
        for cat in cats if isinstance(cats, list) else []:
            gid = str(cat.get("category_id"))
            groups.append({"id": gid, "name": str(cat.get("category_name") or "Group " + gid)})
            known.add(gid)
        prefix = self._PREFIX[section]
        id_field = "series_id" if section == SERIES else "stream_id"
        items = []
        for st in streams:
            if not isinstance(st, dict):
                continue
            sid = st.get(id_field)
            if sid is None:
                continue
            gid = str(st.get("category_id"))
            if gid not in known:
                known.add(gid)
                groups.append({"id": gid, "name": UNGROUPED})
            item = {"k": "%s%s" % (prefix, sid), "n": str(st.get("name") or "%s" % sid),
                    "l": st.get("stream_icon") or st.get("cover") or "", "g": gid, "s": sid}
            if section == VOD:
                item["x"] = st.get("container_extension") or "mp4"
            elif section == SERIES:
                item["p"] = str(st.get("plot") or "")[:600]
            if section != LIVE and st.get("rating"):
                item["r"] = str(st.get("rating"))
            items.append(item)
        return groups, items

    def _stream(self, kind, sid, ext):
        return "%s/%s/%s/%s/%s.%s" % (self.server, kind, urllib.parse.quote(self.username, safe=""),
                                      urllib.parse.quote(self.password, safe=""), sid, ext)

    def stream_url(self, channel, ext="ts"):
        return self._stream("live", channel["s"], ext)

    def movie_url(self, item):
        return self._stream("movie", item["s"], item.get("x") or "mp4")

    def episode_url(self, episode):
        return self._stream("series", episode["id"], episode.get("ext") or "mp4")

    @staticmethod
    def _listings(data, now=None, keep=24):
        now = now or time.time()
        out = []
        for row in (data.get("epg_listings") if isinstance(data, dict) else None) or []:
            if not isinstance(row, dict):
                continue
            start, stop = _num(row.get("start_timestamp")), _num(row.get("stop_timestamp"))
            if start and stop > now - 3600:
                out.append({"title": _b64(row.get("title")), "desc": _b64(row.get("description"))[:600],
                            "start": start, "stop": stop})
        out.sort(key=lambda p: p["start"])
        return out[:keep]

    def short_epg(self, channel, limit=12, deep=False):
        """Programmes for one channel. deep=True also tries the full table some servers use instead."""
        out = self._listings(self._api("get_short_epg", stream_id=channel["s"], limit=limit))
        if not out and deep:
            try:
                out = self._listings(self._api("get_simple_data_table", stream_id=channel["s"]))
            except LiveTVError:
                out = []
        return out

    def movie_info(self, item):
        data = self._api("get_vod_info", vod_id=item["s"])
        info = data.get("info") if isinstance(data, dict) else None
        if not isinstance(info, dict):
            return {}
        bits = [str(info.get(k)) for k in ("releasedate", "duration", "genre") if info.get(k)]
        return {"line": "   ".join(bits), "plot": str(info.get("plot") or info.get("description") or "")[:900]}

    def episodes(self, item):
        """[(season number, [{'id','title','ext','num'}])] sorted by season."""
        data = self._api("get_series_info", series_id=item["s"])
        raw = data.get("episodes") if isinstance(data, dict) else None
        seasons = {}
        if isinstance(raw, dict):
            pairs = raw.items()
        elif isinstance(raw, list):
            pairs = enumerate(raw, 1)
        else:
            pairs = []
        for season, eps in pairs:
            for ep in eps if isinstance(eps, list) else []:
                if not isinstance(ep, dict) or ep.get("id") is None:
                    continue
                number = _num(ep.get("season")) or _num(season)
                seasons.setdefault(number, []).append({
                    "id": ep["id"], "num": _num(ep.get("episode_num")),
                    "title": str(ep.get("title") or "Episode %s" % ep.get("episode_num")),
                    "ext": ep.get("container_extension") or "mp4"})
        out = []
        for number in sorted(seasons):
            out.append((number, sorted(seasons[number], key=lambda e: e["num"])))
        if not out:
            raise LiveTVError("No episodes were found for this series.")
        return out


# --------------------------------------------------------------------------- storage
class Store(object):
    """Playlists, favourites, recents and cached lists, kept as JSON files in one folder."""

    def __init__(self, folder):
        self.folder = folder
        if not os.path.isdir(folder):
            os.makedirs(folder)
        self.playlists = self._read("playlists.json", [])
        self.state = self._read("state.json", {})
        self.state.setdefault("active", None)
        self.state.setdefault("fav", {})
        self.state.setdefault("recent", {})
        self._cache = {}
        self._guide = {}

    def _path(self, name):
        return os.path.join(self.folder, name)

    def _read(self, name, default):
        try:
            with open(self._path(name), "r", encoding="utf-8") as handle:
                return json.load(handle)
        except (OSError, ValueError):
            return default

    def _write(self, name, data):
        tmp = self._path(name + ".tmp")
        with open(tmp, "w", encoding="utf-8") as handle:
            json.dump(data, handle)
        os.replace(tmp, self._path(name))

    def save(self):
        self._write("playlists.json", self.playlists)
        self._write("state.json", self.state)

    # ---- backup
    BACKUP_TAG = "livetv-backup"

    def export(self):
        return {"kind": self.BACKUP_TAG, "version": 1, "saved": int(time.time()),
                "playlists": self.playlists, "state": self.state}

    @classmethod
    def check_backup(cls, data):
        """Return the cleaned (playlists, state) from a backup, or raise LiveTVError."""
        if not isinstance(data, dict) or data.get("kind") != cls.BACKUP_TAG:
            raise LiveTVError("That is not a Live TV backup.")
        playlists = []
        for item in data.get("playlists") or []:
            if not isinstance(item, dict) or not item.get("id") or not item.get("name"):
                continue
            if item.get("type") == "xtream" and item.get("server") and item.get("username") and item.get("password"):
                playlists.append(item)
            elif item.get("type") == "m3u" and str(item.get("url", "")).lower().startswith(("http://", "https://")):
                playlists.append(item)
        if not playlists:
            raise LiveTVError("The backup has no playlists in it.")
        state = data.get("state") if isinstance(data.get("state"), dict) else {}
        ids = set(p["id"] for p in playlists)
        clean = {"active": state.get("active") if state.get("active") in ids else playlists[0]["id"],
                 "fav": dict((k, [str(x) for x in v]) for k, v in (state.get("fav") or {}).items() if k in ids and isinstance(v, list)),
                 "recent": dict((k, [str(x) for x in v]) for k, v in (state.get("recent") or {}).items() if k in ids and isinstance(v, list)),
                 "settings": state.get("settings") if isinstance(state.get("settings"), dict) else {}}
        return playlists, clean

    def restore(self, data):
        playlists, state = self.check_backup(data)
        self.playlists, self.state = playlists, state
        self._cache, self._guide = {}, {}
        self.save()
        return len(playlists)

    # ---- settings
    def setting(self, key, default=None):
        return self.state.get("settings", {}).get(key, default)

    def set_setting(self, key, value):
        self.state.setdefault("settings", {})[key] = value
        self.save()

    # ---- playlists
    def get(self, pid):
        for playlist in self.playlists:
            if playlist["id"] == pid:
                return playlist
        return None

    def active(self):
        playlist = self.get(self.state.get("active"))
        if playlist is None and self.playlists:
            playlist = self.playlists[0]
            self.state["active"] = playlist["id"]
        return playlist

    def set_active(self, pid):
        self.state["active"] = pid
        self.save()

    def add(self, playlist):
        playlist = dict(playlist)
        playlist["id"] = "p%x" % int(time.time() * 1000)
        while self.get(playlist["id"]):
            playlist["id"] += "a"
        self.playlists.append(playlist)
        self.state["active"] = playlist["id"]
        self.save()
        return playlist

    def remove(self, pid):
        self.playlists = [p for p in self.playlists if p["id"] != pid]
        self.state["fav"].pop(pid, None)
        self.state["recent"].pop(pid, None)
        for key in [k for k in self._cache if k[0] == pid]:
            self._cache.pop(key, None)
        self._guide.pop(pid, None)
        for name in os.listdir(self.folder):
            if name.startswith("cache_%s" % pid) or name.startswith("guide_%s" % pid):
                try:
                    os.remove(self._path(name))
                except OSError:
                    pass
        if self.state.get("active") == pid:
            self.state["active"] = self.playlists[0]["id"] if self.playlists else None
        self.save()

    @staticmethod
    def sections(playlist):
        return SECTIONS if playlist and playlist.get("type") == "xtream" else (LIVE,)

    # ---- lists
    def fetch(self, playlist, section=LIVE):
        """Download one section of the playlist and replace its cache. Returns the cache dict."""
        guide = ""
        if playlist.get("type") == "xtream":
            groups, items = Xtream(playlist).load(section)
        else:
            url = (playlist.get("url") or "").strip()
            if not re.match(r"^https?://", url, re.I):
                raise LiveTVError("The playlist link must start with http:// or https://")
            groups, items, guide = parse_m3u(_text(http_get(url, timeout=90)))
        if not items:
            raise LiveTVError("Nothing was found in %s." % SECTION_TITLES[section])
        data = {"time": int(time.time()), "groups": groups, "channels": items, "guide": guide}
        self._write("cache_%s_%s.json" % (playlist["id"], section), data)
        self._cache[(playlist["id"], section)] = data
        return data

    def channels(self, playlist, section=LIVE):
        key = (playlist["id"], section)
        if key not in self._cache:
            data = self._read("cache_%s_%s.json" % key, None)
            if not data and section == LIVE:
                data = self._read("cache_%s.json" % playlist["id"], None)      # written by version 1.0
            if not data:
                return None
            self._cache[key] = data
        return self._cache[key]

    def stream_url(self, playlist, channel):
        if playlist.get("type") == "xtream":
            xt = Xtream(playlist)
            if channel["k"].startswith("v"):
                return xt.movie_url(channel)
            return xt.stream_url(channel, self.setting("ext", "ts"))
        return channel["u"]

    # ---- programme guide for M3U playlists (XMLTV)
    def guide_url(self, playlist):
        if playlist.get("type") == "xtream":
            return ""
        data = self.channels(playlist) or {}
        return (playlist.get("guide") or data.get("guide") or "").strip()

    def guide(self, playlist):
        """Cached XMLTV data {key: [programmes]} or None when nothing is stored yet."""
        pid = playlist["id"]
        if pid not in self._guide:
            data = self._read("guide_%s.json" % pid, None)
            if not data:
                return None
            self._guide[pid] = data
        return self._guide[pid]["data"]

    def guide_age(self, playlist):
        self.guide(playlist)
        stored = self._guide.get(playlist["id"])
        return time.time() - stored["time"] if stored else None

    def fetch_guide(self, playlist):
        url = self.guide_url(playlist)
        data = self.channels(playlist)
        if not url or not data:
            return None
        tmp = self._path("guide_%s.download" % playlist["id"])
        try:
            http_download(url, tmp)
            parsed = parse_xmltv(tmp, data["channels"])
        finally:
            try:
                os.remove(tmp)
            except OSError:
                pass
        stored = {"time": int(time.time()), "data": parsed}
        self._write("guide_%s.json" % playlist["id"], stored)
        self._guide[playlist["id"]] = stored
        return parsed

    # ---- favourites / recents
    def favourites(self, pid):
        return self.state["fav"].setdefault(pid, [])

    def is_favourite(self, pid, key):
        return key in self.favourites(pid)

    def toggle_favourite(self, pid, key):
        favs = self.favourites(pid)
        if key in favs:
            favs.remove(key)
            added = False
        else:
            favs.append(key)
            added = True
        self.save()
        return added

    def add_recent(self, pid, key):
        recent = self.state["recent"].setdefault(pid, [])
        if key in recent:
            recent.remove(key)
        recent.insert(0, key)
        del recent[90:]
        self.save()

    # ---- views
    def group_rows(self, playlist, section=LIVE):
        """[(group id, title)] for the left column."""
        data = self.channels(playlist, section) or {"groups": []}
        everything = {LIVE: "All channels", VOD: "All movies", SERIES: "All series"}[section]
        rows = [(G_SEARCH, "Search"), (G_FAV, "Favourites"), (G_RECENT, "Recently watched"), (G_ALL, everything)]
        rows.extend((g["id"], g["name"]) for g in data["groups"])
        return rows

    def channel_rows(self, playlist, gid, query="", section=LIVE):
        data = self.channels(playlist, section)
        if not data:
            return []
        chans = data["channels"]
        pid = playlist["id"]
        if gid == G_ALL:
            return chans
        if gid == G_SEARCH:
            words = [w for w in query.lower().split() if w]
            if not words:
                return []
            return [c for c in chans if all(w in c["n"].lower() for w in words)]
        if gid in (G_FAV, G_RECENT):
            keys = self.favourites(pid) if gid == G_FAV else self.state["recent"].get(pid, [])
            index = dict((c["k"], c) for c in chans)
            return [index[k] for k in keys if k in index]
        return [c for c in chans if c["g"] == gid]
