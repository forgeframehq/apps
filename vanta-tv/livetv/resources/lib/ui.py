# -*- coding: utf-8 -*-
"""Live TV - one window with three views: browse (with preview), full-screen watching, programme guide."""
import json
import threading
import time

import xbmc
import xbmcgui

import core
import layout as L

MAX_ROWS = 1500
GROUP_DELAY = 0.35     # seconds the selection must rest on a group before its channels are loaded
EPG_TTL = 900

A_LEFT, A_RIGHT, A_UP, A_DOWN, A_PAGE_UP, A_PAGE_DOWN = 1, 2, 3, 4, 5, 6
A_BACK = (9, 10, 92)            # parent dir, previous menu, nav back
A_NEXT, A_PREV = 14, 15
A_STOP = 13
A_CONTEXT = 117
A_CH_UP, A_CH_DOWN = 184, 185

LIST, FULL, GUIDE = "list", "full", "guide"
# result groups of the search across everything: (row id, title, section it behaves as)
SEARCH_ROWS = (("s:live", "Channels", core.LIVE), ("s:prog", "On now and next", core.LIVE),
               ("s:vod", "Movies", core.VOD), ("s:series", "Series", core.SERIES))
SEARCH_CAP = 300
PL, GRP, ADD = "pl", "grp", "add"


def log(msg):
    xbmc.log("[Live TV] %s" % msg, xbmc.LOGINFO)


def notify(msg):
    xbmcgui.Dialog().notification("Live TV", msg, xbmcgui.NOTIFICATION_INFO, 3500)


def clock(ts):
    return time.strftime("%H:%M", time.localtime(ts)) if ts else ""


def span(prog):
    return "%s - %s" % (clock(prog["start"]), clock(prog["stop"]))


class LiveTV(xbmcgui.WindowXML):
    # no __init__ on purpose: call setup() after creating the window

    def setup(self, store):
        self.store = store
        self.section = core.LIVE
        self.mode = LIST
        self.buf = ""               # which copy of the list is showing ("" or "b"), see layout.C_CHANNELS_B
        active = store.active()
        self.expanded = active["id"] if active else None    # playlist whose groups are shown in the side panel
        self.tree = []              # side panel rows: {'kind','id','title'}
        self.rows = []              # items shown in the middle column
        self.row_items = {}         # key -> ListItem, to fill in "now on" text later
        self.gpos = -1
        self.cpos = -1
        self.query = ""
        self.found = None           # results of the search across everything: {'q', 'rows': {id: [items]}}
        self.pending_g = None       # group the selection moved to, waiting for GROUP_DELAY before it is filled
        self.g_moved = 0
        self.alive = False
        self.shown_key = None       # item whose details are in the info pane
        self.moved_at = 0
        self.job = None             # (kind, key, due): one debounced lookup for the focused item
        self.epg_cache = {}         # key -> (time fetched, programmes, deep)   (Xtream)
        self.epg_queue = []         # keys the guide is waiting for
        self.guide_loading = False  # XMLTV download running
        self.playing = None         # {'rows','idx','key','since','started','misses'}
        self.osd = False            # watching bar has the focus
        self.banner_until = 0
        self.bars_at = 0
        self.g_rows, self.g_top, self.g_row, self.g_t0, self.g_time = [], 0, 0, 0, 0
        self.g_dirty = False
        self.minute = 0
        self.lock = threading.RLock()
        self._ctl = {}

    def ctl(self, cid):
        if cid not in self._ctl:
            self._ctl[cid] = self.getControl(cid)
        return self._ctl[cid]

    # ------------------------------------------------------------------ lifecycle
    def onInit(self):
        try:
            self._ctl = {}
            first = not self.alive
            self.alive = True
            self.setProperty("mode", self.mode)
            if first:
                threading.Thread(target=self._watch, daemon=True).start()
                if not self.store.playlists:
                    self._fill_groups()
                    self.set_mode(LIST, groups=True)
                    self.add_playlist()
                    return
            keep_g, keep_c = self.gpos, self.cpos
            self._fill_groups(keep_g if keep_g >= 0 else None)
            if 0 < keep_c < len(self.rows):
                self.items().selectItem(keep_c)
            if self.mode == FULL and not self.playing:
                self.mode = LIST
            self.set_mode(self.mode, groups=first)
            if first:
                self._start_guide_download()
        except Exception as exc:            # never leave the user on a dead screen
            log("onInit failed: %r" % exc)
            notify("Something went wrong opening Live TV.")

    def shutdown(self):
        self.alive = False
        if self.playing:
            try:
                xbmc.Player().stop()
            except Exception:
                pass
            self.playing = None
        self.close()

    def set_mode(self, mode, groups=False):
        self.mode = mode
        self.osd = False
        self.setProperty("mode", mode)
        if mode != FULL:
            self.setProperty("banner", "")
            self.banner_until = 0
        if mode == LIST:
            self.setFocusId(L.C_GROUPS if (groups or not self.rows) else self.items_id())
            self.shown_key = None           # redraw the pane (its hint depends on what is playing)
        else:
            self.setFocusId(L.C_KEYS)

    def playlist(self):
        return self.store.active()

    def row(self):
        return self.tree[self.gpos] if 0 <= self.gpos < len(self.tree) else None

    def items_id(self):
        """Live channels are a list of rows; movies and series are a grid of posters."""
        return self._list_for(self.buf)

    def _list_for(self, buf):
        if self.section == core.LIVE:
            return L.C_CHANNELS_B if buf else L.C_CHANNELS
        return L.C_GRID_B if buf else L.C_GRID

    @staticmethod
    def _buffer_ids(buf):
        return (L.C_CHANNELS_B, L.C_GRID_B) if buf else (L.C_CHANNELS, L.C_GRID)

    def items(self):
        return self.ctl(self.items_id())

    # ------------------------------------------------------------------ side panel and channel list
    def _build_tree(self):
        rows = []
        for playlist in self.store.playlists:
            is_open = playlist["id"] == self.expanded
            rows.append({"kind": PL, "id": playlist["id"], "title": playlist["name"], "open": is_open,
                         "type": "Xtream" if playlist.get("type") == "xtream" else "M3U"})
            if is_open and self.found:
                found = self.found["rows"]
                rows.append({"kind": GRP, "id": "s:edit", "title": "Search: %s" % self.found["q"]})
                for sid, title, section in SEARCH_ROWS:
                    rows.append({"kind": GRP, "id": sid, "title": title, "sec": section, "count": len(found[sid])})
                rows.append({"kind": GRP, "id": "s:close", "title": "Close search"})
            elif is_open:
                for gid, title in self.store.group_rows(playlist, self.section):
                    rows.append({"kind": GRP, "id": gid, "title": title})
        rows.append({"kind": ADD, "id": "", "title": "Add playlist"})
        return rows

    def _fill_groups(self, select=None):
        playlist = self.playlist()
        if self.expanded and (not playlist or playlist["id"] != self.expanded):
            self.expanded = playlist["id"] if playlist else None
        sections = self.store.sections(playlist)
        if self.section not in sections:
            self.section = core.LIVE
        self.setProperty("playlist", playlist["name"] if playlist else "No playlist yet")
        self.setProperty("xtream", "1" if len(sections) > 1 else "")
        self.setProperty("section", self.section)
        ctrl = self.ctl(L.C_GROUPS)
        self.tree = self._build_tree()
        data = self.store.channels(playlist, self.section) if playlist else None
        counts = {}
        if data and self.expanded:
            for ch in data["channels"]:
                counts[ch["g"]] = counts.get(ch["g"], 0) + 1
            counts[core.G_ALL] = len(data["channels"])
            counts[core.G_FAV] = len(self.store.channel_rows(playlist, core.G_FAV, section=self.section))
        items = []
        header = 0
        for index, row in enumerate(self.tree):
            item = xbmcgui.ListItem(label=row["title"])
            item.setProperty("kind", row["kind"])
            if row["kind"] == PL:
                item.setLabel2(row["type"])
                item.setProperty("open", "1" if row["open"] else "")
                if row["open"] or (playlist and row["id"] == playlist["id"]):
                    header = index
            elif row["kind"] == GRP and "count" in row:
                item.setLabel2(str(row["count"]))
            elif row["kind"] == GRP and counts.get(row["id"]):
                item.setLabel2(str(counts[row["id"]]))
            items.append(item)
        ctrl.reset()                            # cleared right before refilling, so the gap is as short as possible
        ctrl.addItems(items)
        if select is None and self.found and self.expanded:
            # land on the first kind of result that has something in it
            first = [i for i, r in enumerate(self.tree) if r.get("count")]
            select = first[0] if first else header + 1
        if select is None:
            if self.expanded and playlist:
                groups = sum(1 for r in self.tree if r["kind"] == GRP)
                # open on favourites when there are some, otherwise on the first real group
                if counts.get(core.G_FAV):
                    select = header + 2
                elif groups > 4:
                    select = header + 5
                else:
                    select = header + 4
            else:
                select = header
        select = min(max(select, 0), len(self.tree) - 1)
        ctrl.selectItem(select)
        self.gpos = select
        self._fill_channels()
        if playlist and self.expanded and not data:
            self.setProperty("empty", "%s has not been loaded yet. Choose Refresh." % core.SECTION_TITLES[self.section])

    def _fill_channels(self):
        """Fill the hidden copy of the list, then swap it in with one property change (no empty frame)."""
        nb = "" if self.buf else "b"
        had_focus = self.getFocusId() in (L.C_CHANNELS, L.C_CHANNELS_B, L.C_GRID, L.C_GRID_B)
        try:
            self._fill_into(nb)
        finally:
            self.buf = nb
            self.setProperty("buf", nb)
            if had_focus:
                self.setFocusId(self.items_id())

    def _fill_into(self, nb):
        playlist = self.playlist()
        for cid in self._buffer_ids(nb):
            self.ctl(cid).reset()               # hidden, so clearing it is never seen
        ctrl = self.ctl(self._list_for(nb))
        self.rows = []
        self.row_items = {}
        self.cpos = -1
        self.shown_key = None
        self.pending_g = None
        row = self.row()
        self.setProperty("group", "")
        if not playlist:
            self._show_item(None)
            self.setProperty("empty", "Add a playlist to start.")
            return
        if row is None or row["kind"] != GRP:
            self._show_item(None)
            if row and row["kind"] == PL:
                self.setProperty("empty", "Press OK to close this playlist. Hold OK to reload, rename or remove it."
                                 if row["open"] else "Press OK to open this playlist.")
            else:
                self.setProperty("empty", "Press OK to add another playlist.")
            return
        gid, title = row["id"], row["title"]
        if gid.startswith("s:"):
            if "sec" in row:
                self.section = row["sec"]           # results behave like the kind of thing they are
                self.setProperty("section", self.section)
                ctrl = self.ctl(self._list_for(nb))
            rows = self.found["rows"].get(gid, []) if self.found else []
            self.setProperty("group", "Search: %s   /   %s" % (self.found["q"], title) if (self.found and "sec" in row) else "")
        else:
            rows = self.store.channel_rows(playlist, gid, "", self.section)
            self.setProperty("group", "" if gid == core.G_SEARCH else title)
        total = len(rows)
        self.rows = rows[:MAX_ROWS]
        if not self.rows:
            self._show_item(None)
            what = {core.LIVE: "channel", core.VOD: "movie", core.SERIES: "series"}[self.section]
            if gid == core.G_SEARCH:
                msg = "Press OK to search channels, programmes, movies and series at once."
            elif gid == "s:edit":
                msg = "Press OK to search for something else."
            elif gid == "s:close":
                msg = "Press OK to go back to your groups."
            elif gid == "s:prog":
                msg = "No programme matches among the channels whose guide has been loaded so far."
            elif gid.startswith("s:"):
                msg = "Nothing here matches \"%s\"." % self.found["q"]
            elif gid == core.G_FAV:
                msg = "No favourites yet. Hold OK on a %s to add it." % what
            elif gid == core.G_RECENT:
                msg = "What you watch will appear here."
            else:
                msg = "Nothing in this group."
            self.setProperty("empty", msg)
            return
        self.setProperty("empty", "")
        favs = set(self.store.favourites(playlist["id"]))
        live = self.section == core.LIVE
        items = []
        for number, ch in enumerate(self.rows, 1):
            item = xbmcgui.ListItem(label=ch["n"])
            item.setLabel2(str(number))
            if ch.get("l"):
                item.setArt({"icon": ch["l"], "thumb": ch["l"]})
            item.setProperty("fav", "1" if ch["k"] in favs else "")
            if live:
                item.setProperty("two", "1")           # fixed two-line row, so arriving programme text never shifts it
                prog = ch.get("_p")
                item.setProperty("now", "%s   %s" % (span(prog), prog["title"]) if prog else self._now_text(ch))
            elif ch.get("r"):
                item.setProperty("rating", ch["r"])
            self.row_items[ch["k"]] = item
            items.append(item)
        ctrl.addItems(items)
        if total > MAX_ROWS:
            self.setProperty("group", "%s (first %d of %d, use Search for the rest)" % (title, MAX_ROWS, total))

    def _now_text(self, ch):
        listings = self.listings(ch)
        first = self.now_next(listings)[0] if listings else None
        return "%s   %s" % (span(first), first["title"]) if first else ""

    # ------------------------------------------------------------------ programme data
    def listings(self, ch):
        """Programmes for a live channel, [] when there are none, None when not fetched yet."""
        playlist = self.playlist()
        if not playlist:
            return []
        if playlist.get("type") == "xtream":
            cached = self.epg_cache.get(ch["k"])
            if cached and cached[0] > time.time() - EPG_TTL:
                return cached[1]
            return None
        guide = self.store.guide(playlist)
        if guide is None:
            return None if self.guide_loading else []
        return guide.get(ch["k"], [])

    @staticmethod
    def now_next(listings, now=None):
        now = now or time.time()
        current = [p for p in listings if p["stop"] > now]
        return (current[0] if current else None, current[1] if len(current) > 1 else None)

    def _start_guide_download(self, force=False):
        playlist = self.playlist()
        if not playlist or self.guide_loading or not self.store.guide_url(playlist):
            return
        age = self.store.guide_age(playlist)
        if not force and age is not None and age < 12 * 3600:
            return
        self.guide_loading = True
        self.setProperty("guide.status", "Loading the programme guide ...")
        threading.Thread(target=self._guide_download, args=(playlist,), daemon=True).start()

    def _guide_download(self, playlist):
        status = ""
        try:
            self.store.fetch_guide(playlist)
        except core.LiveTVError as exc:
            status = "Programme guide: %s" % exc
        except Exception as exc:
            log("guide download failed: %r" % exc)
            status = "The programme guide could not be loaded."
        self.guide_loading = False
        if not self.alive:
            return
        self.setProperty("guide.status", status)
        if self.section == core.LIVE:
            for key, item in list(self.row_items.items()):
                ch = self._find(key)
                if ch:
                    item.setProperty("now", self._now_text(ch))
        self.shown_key = None           # redraw the info pane with the new data
        self.g_dirty = True

    # ------------------------------------------------------------------ info pane
    def _bar(self, cid, width, prog):
        """Size a progress bar to how far through 'prog' we are."""
        try:
            bar = self.ctl(cid)
            now = time.time()
            if prog and prog["stop"] > prog["start"] and prog["start"] <= now:
                part = min(max((now - prog["start"]) / float(prog["stop"] - prog["start"]), 0.0), 1.0)
                bar.setWidth(max(int(width * part), 4))
                bar.setVisible(True)
            else:
                bar.setVisible(False)
        except Exception as exc:
            log("bar failed: %r" % exc)

    def _show_item(self, ch):
        self.setProperty("ch.name", ch["n"] if ch else "")
        self.setProperty("ch.logo", (ch.get("l") or "") if ch else "")
        for key in ("info.h1", "info.t1", "info.d1", "info.h2", "info.t2", "hint"):
            self.setProperty(key, "")
        self._bar(L.C_PANE_BAR, L.PANE_BAR_W, None)
        self.job = None
        if ch is None:
            return
        if self.section == core.LIVE:
            watching = self.playing and self.playing["key"] == ch["k"]
            self.setProperty("hint", "OK for full screen   -   hold OK for options" if watching
                             else "OK to preview   -   hold OK for options")
            listings = self.listings(ch)
            cached = self.epg_cache.get(ch["k"])
            if listings is None or (not listings and cached and not cached[2]):
                self.job = ("epg", ch["k"], time.time() + 0.5)      # wait until the user stops moving
                if listings is not None:
                    self._show_epg(listings)
            else:
                self._show_epg(listings)
        elif self.section == core.VOD:
            self.setProperty("hint", "OK to play   -   hold OK for options")
            if ch.get("r"):
                self.setProperty("info.h1", "Rating %s" % ch["r"])
            self.job = ("movie", ch["k"], time.time() + 0.6)
        else:
            self.setProperty("hint", "OK for episodes   -   hold OK for options")
            if ch.get("r"):
                self.setProperty("info.h1", "Rating %s" % ch["r"])
            self.setProperty("info.d1", ch.get("p", ""))

    def _show_epg(self, listings):
        first, second = self.now_next(listings)
        self._bar(L.C_PANE_BAR, L.PANE_BAR_W, first)
        if not first:
            self.setProperty("info.h1", "")
            self.setProperty("info.t1", "No programme information")
            return
        self.setProperty("info.h1", "NOW   %s" % span(first))
        self.setProperty("info.t1", first["title"])
        self.setProperty("info.d1", first["desc"])
        if second:
            self.setProperty("info.h2", "NEXT   %s" % span(second))
            self.setProperty("info.t2", second["title"])

    def _find(self, key):
        for pool in (self.rows, self.g_rows, self.playing["rows"] if self.playing else ()):
            for ch in pool:
                if ch["k"] == key:
                    return ch
        return None

    def _fetch_epg(self, key, deep=False):
        playlist, ch = self.playlist(), self._find(key)
        if not playlist or ch is None or playlist.get("type") != "xtream":
            return
        try:
            listings = core.Xtream(playlist).short_epg(ch, deep=deep)
        except core.LiveTVError:
            listings = []
        except Exception as exc:
            log("epg failed: %r" % exc)
            listings = []
        self.epg_cache[key] = (time.time(), listings, deep)
        item = self.row_items.get(key)
        if item is not None and self.section == core.LIVE:
            item.setProperty("now", self._now_text(ch))
        if key == self.shown_key and self.section == core.LIVE:
            self._show_epg(listings)
        if self.playing and self.playing["key"] == key:
            self._banner_text(ch)
        self.g_dirty = True

    def _fetch_movie(self, key):
        playlist, ch = self.playlist(), self._find(key)
        if not playlist or ch is None:
            return
        try:
            info = core.Xtream(playlist).movie_info(ch)
        except Exception:
            info = {}
        if key == self.shown_key:
            self.setProperty("info.t1", info.get("line", ""))
            self.setProperty("info.d1", info.get("plot", ""))

    # ------------------------------------------------------------------ background loop
    def _sync(self):
        """React to a moved selection (called after key presses and a few times a second)."""
        if not self.alive or self.mode != LIST or not self.lock.acquire(False):
            return
        try:
            now = time.time()
            gpos = self.ctl(L.C_GROUPS).getSelectedPosition()
            if gpos != self.gpos and 0 <= gpos < len(self.tree):
                self.gpos = gpos
                self.pending_g = gpos
                self.g_moved = now
                row = self.tree[gpos]
                self.setProperty("group", row["title"] if row["kind"] == GRP and not row["id"].startswith("__") else "")
            if self.pending_g is not None and (now - self.g_moved >= GROUP_DELAY or self.getFocusId() != L.C_GROUPS):
                row = self.tree[self.pending_g] if self.pending_g < len(self.tree) else None
                if not (row and row["kind"] == GRP and row["id"] == core.G_SEARCH):
                    self.query = ""
                self._fill_channels()
                return
            cpos = self.items().getSelectedPosition() if self.rows else -1
            ch = self.rows[cpos] if 0 <= cpos < len(self.rows) else None
            key = ch["k"] if ch else None
            if key != self.shown_key:
                self.cpos = cpos
                self.shown_key = key
                self.moved_at = time.time()
                self._show_item(ch)
        except Exception as exc:
            log("sync failed: %r" % exc)
        finally:
            self.lock.release()

    def _watch(self):
        monitor = xbmc.Monitor()
        while self.alive and not monitor.abortRequested():
            if monitor.waitForAbort(0.25):
                break
            if not self.alive:
                break
            try:
                self._tick()
            except Exception as exc:
                log("tick failed: %r" % exc)

    def _tick(self):
        now = time.time()
        self._sync()
        job = self.job
        if job and now >= job[2]:
            self.job = None
            if job[0] == "epg":
                self._fetch_epg(job[1], deep=True)
            else:
                self._fetch_movie(job[1])
        elif self.epg_queue and self.mode == GUIDE:
            key = self.epg_queue.pop(0)
            if key not in self.epg_cache or self.epg_cache[key][0] < now - EPG_TTL:
                self._fetch_epg(key)
        elif self.mode == LIST and self.section == core.LIVE and now - self.moved_at > 0.8:
            self._prefetch_rows()
        if self.banner_until and now > self.banner_until:
            self.hide_banner()
        self._check_playback(now)
        if now - self.bars_at > 20:
            self.bars_at = now
            self._refresh_bars()
        minute = int(now // 60)
        if minute != self.minute:
            self.minute = minute
            self.g_dirty = True
        if self.g_dirty and self.mode == GUIDE:
            self.g_dirty = False
            with self.lock:
                self.render_guide()

    def _prefetch_rows(self):
        """Fill in 'now on' for the rows around the selection, one request per tick."""
        playlist = self.playlist()
        if not playlist or playlist.get("type") != "xtream" or not self.rows:
            return
        start = max(self.cpos - 1, 0)
        for ch in self.rows[start:start + 10]:
            if ch["k"] not in self.epg_cache:
                self._fetch_epg(ch["k"])
                return

    def _refresh_bars(self):
        if self.mode == LIST and self.section == core.LIVE and self.shown_key:
            ch = self._find(self.shown_key)
            listings = self.listings(ch) if ch else None
            if listings:
                self._show_epg(listings)
        if self.playing and self.mode == FULL and self.banner_until:
            self._banner_text(self.playing["rows"][self.playing["idx"]])

    def _check_playback(self, now):
        play = self.playing
        if not play:
            return
        active = xbmc.Player().isPlaying()
        if active:
            play["started"] = True
            play["misses"] = 0
            return
        play["misses"] += 1
        failed = not play["started"] and now - play["since"] > 25
        ended = play["started"] and play["misses"] >= 8 and now - play["since"] > 4
        if failed or ended:
            name = play["rows"][play["idx"]]["n"]
            self.playing = None
            if self.mode == FULL:
                self.set_mode(LIST)
            self.shown_key = None
            notify("%s did not start." % name if failed else "%s stopped." % name)

    # ------------------------------------------------------------------ input
    def onAction(self, action):
        try:
            aid = action.getId()
            if self.mode == FULL:
                self._full_action(aid)
            elif self.mode == GUIDE:
                self._guide_action(aid)
            else:
                self._list_action(aid)
        except Exception as exc:
            log("onAction failed: %r" % exc)

    def _list_action(self, aid):
        focus = self.getFocusId()
        if aid in A_BACK:
            if focus == self.items_id():
                self.setFocusId(L.C_GROUPS)         # first Back returns to the side panel
            elif focus == L.C_GROUPS:
                self.shutdown()                     # second Back leaves (and stops what is playing)
            else:
                self.setFocusId(L.C_GROUPS)
            return
        if aid == A_STOP and self.playing:
            self.stop_playing()
            return
        if aid == A_CONTEXT:
            if focus == self.items_id():
                self.item_menu()
                return
            if focus == L.C_GROUPS:
                self._sync()
                row = self.row()
                if row and row["kind"] == PL:
                    self.playlist_menu(self.store.get(row["id"]))
                return
        self._sync()

    def _full_action(self, aid):
        if self.osd:
            if aid in A_BACK:
                self.hide_banner()
            elif aid in (A_LEFT, A_RIGHT):
                self.banner_until = time.time() + 12        # still using the buttons
            elif aid in (A_UP, A_CH_DOWN, A_PREV, A_PAGE_UP):
                self.zap(-1)
            elif aid in (A_DOWN, A_CH_UP, A_NEXT, A_PAGE_DOWN):
                self.zap(1)
            elif aid == A_STOP:
                self.stop_playing()
            return
        if aid in A_BACK and self.banner_until:
            self.hide_banner()                  # first Back only clears the channel bar
        elif aid in A_BACK or aid == A_LEFT:
            self.set_mode(LIST)
        elif aid in (A_UP, A_CH_DOWN, A_PREV, A_PAGE_UP):
            self.zap(-1)
        elif aid in (A_DOWN, A_CH_UP, A_NEXT, A_PAGE_DOWN):
            self.zap(1)
        elif aid == A_RIGHT:
            self.open_guide()
        elif aid == A_STOP:
            self.stop_playing()
        elif aid == A_CONTEXT:
            self.show_banner(focus=True)

    def onClick(self, control_id):
        try:
            if control_id == L.C_KEYS:
                if self.mode == GUIDE:
                    self.guide_select()
                elif self.mode == FULL:
                    self.show_banner(focus=True)        # OK while watching: info bar with options
            elif control_id in L.C_OSD:
                self.osd_click(L.C_OSD.index(control_id))
            elif control_id == L.C_GROUPS:
                self._sync()
                if self.pending_g is not None:
                    self._fill_channels()
                row = self.row()
                if row is None:
                    return
                if row["kind"] == PL:
                    self.toggle_playlist(self.store.get(row["id"]))
                elif row["kind"] == ADD:
                    self.add_playlist()
                elif row["id"] in (core.G_SEARCH, "s:edit"):
                    self.search()
                elif row["id"] == "s:close":
                    self.close_search()
                elif self.rows:
                    self.setFocusId(self.items_id())
            elif control_id in (L.C_CHANNELS, L.C_GRID, L.C_CHANNELS_B, L.C_GRID_B):
                self._sync()
                self.activate()
            elif control_id == L.C_PLAYLISTS:
                self.settings_menu()
            elif control_id == L.C_REFRESH:
                self.refresh()
            elif control_id == L.C_GUIDE:
                self.open_guide()
            elif control_id == L.C_SEARCH:
                self.search()
            elif control_id == L.C_LIVE:
                self.set_section(core.LIVE)
            elif control_id == L.C_MOVIES:
                self.set_section(core.VOD)
            elif control_id == L.C_SERIES:
                self.set_section(core.SERIES)
        except core.LiveTVError as exc:
            xbmcgui.Dialog().ok("Live TV", str(exc))
        except Exception as exc:
            log("onClick failed: %r" % exc)
            notify("Something went wrong.")

    # ------------------------------------------------------------------ playing
    def current(self):
        pos = self.items().getSelectedPosition()
        return self.rows[pos] if 0 <= pos < len(self.rows) else None

    def _item(self, ch, url):
        item = xbmcgui.ListItem(label=ch["n"], path=url)
        if ch.get("l"):
            item.setArt({"icon": ch["l"], "thumb": ch["l"], "poster": ch["l"]})
        try:
            item.getVideoInfoTag().setTitle(ch["n"])
        except Exception:
            pass
        return item

    def is_playing(self, ch):
        return bool(self.playing and self.playing["key"] == ch["k"] and xbmc.Player().isPlaying())

    def activate(self):
        playlist, ch = self.playlist(), self.current()
        if not playlist or ch is None:
            return
        if self.section == core.LIVE:
            pos = self.items().getSelectedPosition()
            # first OK previews the channel beside the list, OK again on it goes full screen
            self.play_live(self.rows, pos, full=self.is_playing(ch) or not self.store.setting("preview", True))
        elif self.section == core.VOD:
            self.play_file(ch, self.store.stream_url(playlist, ch), ch["k"])
        else:
            self.series_menu(ch)

    def play_live(self, rows, idx, full=True):
        playlist = self.playlist()
        if not playlist or not rows:
            return
        ch = rows[idx]
        same = self.is_playing(ch)
        if not same:
            url = self.store.stream_url(playlist, ch)
            xbmc.Player().play(url, self._item(ch, url), True)      # windowed: the picture stays in this window
            self.store.add_recent(playlist["id"], ch["k"])
        self.playing = {"rows": list(rows), "idx": idx, "key": ch["k"], "since": time.time(),
                        "started": bool(same), "misses": 0}
        self.setProperty("playing.name", ch["n"])
        if full:
            self.set_mode(FULL)
            self.show_banner()
        else:
            self.shown_key = None           # the pane hint changes to "OK for full screen"

    def play_file(self, ch, url, recent_key):
        """Movies and episodes use Kodi's own full player so seeking, audio and subtitles work."""
        playlist = self.playlist()
        self.playing = None
        self.setProperty("banner", "")
        self.store.add_recent(playlist["id"], recent_key)
        xbmc.Player().play(url, self._item(ch, url))

    def stop_playing(self):
        if self.playing:
            self.playing = None
            xbmc.Player().stop()
        if self.mode == FULL:
            self.set_mode(LIST)
        self.shown_key = None

    def zap(self, step):
        play = self.playing
        if not play or len(play["rows"]) < 2:
            return
        idx = (play["idx"] + step) % len(play["rows"])
        rows = play["rows"]
        self.play_live(rows, idx)
        if 0 <= idx < len(self.rows) and self.rows[idx]["k"] == rows[idx]["k"]:
            self.items().selectItem(idx)      # keep the list on the channel being watched
            self.cpos = idx

    # ---- the bar shown while watching
    def show_banner(self, focus=False):
        play = self.playing
        if not play:
            return
        ch = play["rows"][play["idx"]]
        playlist = self.playlist()
        self.setProperty("banner.num", str(play["idx"] + 1))
        self.setProperty("banner.name", ch["n"])
        self.setProperty("banner.logo", ch.get("l") or "")
        fav = bool(playlist and self.store.is_favourite(playlist["id"], ch["k"]))
        self.setProperty("osd.fav", "Unfavourite" if fav else "Favourite")
        self._banner_text(ch)
        self.setProperty("banner", "1")
        if focus:
            self.osd = True
            self.banner_until = time.time() + 12
            self.setFocusId(L.C_OSD[0])
        else:
            self.osd = False
            self.banner_until = time.time() + 6
            self.setFocusId(L.C_KEYS)

    def hide_banner(self):
        self.banner_until = 0
        self.osd = False
        self.setProperty("banner", "")
        if self.mode == FULL:
            self.setFocusId(L.C_KEYS)

    def _banner_text(self, ch):
        listings = self.listings(ch)
        cached = self.epg_cache.get(ch["k"])
        if listings is None or (not listings and cached and not cached[2]):
            self.job = ("epg", ch["k"], time.time() + 0.8)
        first, second = self.now_next(listings or [])
        self._bar(L.C_OSD_BAR, L.OSD_BAR_W, first)
        if first:
            self.setProperty("banner.now", "%s   %s" % (span(first), first["title"]))
        else:
            self.setProperty("banner.now", "" if listings is None else "No programme information")
        self.setProperty("banner.next", "Next   %s   %s" % (span(second), second["title"]) if second else "")

    def osd_click(self, index):
        play = self.playing
        if not play:
            self.set_mode(LIST)
            return
        ch = play["rows"][play["idx"]]
        if index == 0:
            self.set_mode(LIST)
        elif index == 1:
            self.hide_banner()
            self.open_guide()
        elif index == 2:
            playlist = self.playlist()
            added = self.store.toggle_favourite(playlist["id"], ch["k"])
            notify("Added to favourites" if added else "Removed from favourites")
            item = self.row_items.get(ch["k"])
            if item is not None:
                item.setProperty("fav", "1" if added else "")
            self.setProperty("osd.fav", "Unfavourite" if added else "Favourite")
            self.banner_until = time.time() + 12
        elif index == 3:
            choice = xbmcgui.Dialog().contextmenu(["Audio", "Subtitles", "All player controls"])
            command = {0: "ActivateWindow(osdaudiosettings)", 1: "ActivateWindow(osdsubtitlesettings)",
                       2: "ActivateWindow(fullscreenvideo)"}.get(choice)
            if command:
                self.hide_banner()
                xbmc.executebuiltin(command)
        elif index == 4:
            self.stop_playing()

    def series_menu(self, ch):
        playlist = self.playlist()
        dialog = xbmcgui.Dialog()
        progress = xbmcgui.DialogProgress()
        progress.create("Series", "Loading %s ..." % ch["n"])
        try:
            seasons = core.Xtream(playlist).episodes(ch)
        finally:
            progress.close()
        while True:
            if len(seasons) == 1:
                pick = 0
            else:
                pick = dialog.select(ch["n"], ["Season %d   (%d episodes)" % (n, len(eps)) for n, eps in seasons])
                if pick < 0:
                    return
            number, eps = seasons[pick]
            choice = dialog.select("%s - Season %d" % (ch["n"], number),
                                   ["%d. %s" % (e["num"], e["title"]) if e["num"] else e["title"] for e in eps])
            if choice < 0:
                if len(seasons) == 1:
                    return
                continue
            episode = eps[choice]
            label = dict(ch, n="%s - S%02dE%02d" % (ch["n"], number, episode["num"]))
            self.play_file(label, core.Xtream(playlist).episode_url(episode), ch["k"])
            return

    # ------------------------------------------------------------------ menus
    def toggle_favourite(self, ch):
        playlist = self.playlist()
        added = self.store.toggle_favourite(playlist["id"], ch["k"])
        notify("Added to favourites" if added else "Removed from favourites")
        pos = self.items().getSelectedPosition()
        self._fill_groups(self.gpos)
        if self.rows:
            self.items().selectItem(min(max(pos, 0), len(self.rows) - 1))

    def item_menu(self):
        playlist, ch = self.playlist(), self.current()
        if not playlist or ch is None:
            return
        fav = self.store.is_favourite(playlist["id"], ch["k"])
        options = ["Remove from favourites" if fav else "Add to favourites"]
        if self.section == core.LIVE:
            options += ["Watch full screen", "Programme guide"]
        else:
            options += ["Play"]
        choice = xbmcgui.Dialog().contextmenu(options)
        if choice == 0:
            self.toggle_favourite(ch)
            self.set_mode(LIST)
        elif choice == 1:
            if self.section == core.LIVE:
                self.play_live(self.rows, self.items().getSelectedPosition())
            else:
                self.activate()
        elif choice == 2:
            self.open_guide()

    def search(self):
        """One search across channels, programmes, movies and series of the playlist in use."""
        playlist = self.playlist()
        if not playlist:
            self.add_playlist()
            return
        text = xbmcgui.Dialog().input("Search everything", self.found["q"] if self.found else "", xbmcgui.INPUT_ALPHANUM)
        if not text or not text.strip():
            return
        query = text.strip()
        words = [w for w in query.lower().split() if w]
        match = lambda name: all(w in name.lower() for w in words)
        rows = dict((sid, []) for sid, _, _ in SEARCH_ROWS)
        ids = {core.LIVE: "s:live", core.VOD: "s:vod", core.SERIES: "s:series"}
        sections = self.store.sections(playlist)
        progress = None
        for section in sections:
            data = self.store.channels(playlist, section)
            if not data and section != core.LIVE:
                # movies / series have not been opened yet: load them once so they can be searched
                if progress is None:
                    progress = xbmcgui.DialogProgress()
                    progress.create("Search", "Loading %s ..." % core.SECTION_TITLES[section])
                else:
                    progress.update(50, "Loading %s ..." % core.SECTION_TITLES[section])
                try:
                    data = self.store.fetch(playlist, section)
                except Exception as exc:
                    log("search could not load %s: %r" % (section, exc))
                    data = None
            if data:
                rows[ids[section]] = [c for c in data["channels"] if match(c["n"])][:SEARCH_CAP]
        if progress is not None:
            progress.close()
        # programmes: from whatever guide data is already on the device
        live = self.store.channels(playlist, core.LIVE)
        if live:
            now = time.time()
            if playlist.get("type") == "xtream":
                known = dict((k, v[1]) for k, v in self.epg_cache.items())
            else:
                known = self.store.guide(playlist) or {}
            if known:
                for ch in live["channels"]:
                    for prog in known.get(ch["k"], ()):
                        if prog["stop"] > now and match(prog["title"]):
                            rows["s:prog"].append(dict(ch, _p=prog))
                            break
                    if len(rows["s:prog"]) >= SEARCH_CAP:
                        break
                rows["s:prog"].sort(key=lambda c: c["_p"]["start"])
        if self.playing and self.section != core.LIVE:
            self.stop_playing()
        self.found = {"q": query, "rows": rows}
        self.expanded = playlist["id"]
        self.query = ""
        self._fill_groups()
        total = sum(len(v) for v in rows.values())
        if not total:
            notify("Nothing matches \"%s\"." % query)
        self.set_mode(LIST, groups=not self.rows)

    def close_search(self):
        self.found = None
        self.section = core.LIVE
        self.query = ""
        self._fill_groups()
        self.set_mode(LIST, groups=True)

    def set_section(self, section):
        playlist = self.playlist()
        if not playlist:
            self.add_playlist()
            return
        if section not in self.store.sections(playlist):
            notify("%s needs an Xtream Codes playlist." % core.SECTION_TITLES[section])
            return
        if section != core.LIVE and self.playing:
            self.stop_playing()
        self.found = None
        self.section = section
        self.expanded = playlist["id"]
        self.query = ""
        self.gpos = -1
        if not self.store.channels(playlist, section):
            self.refresh()
        else:
            self._fill_groups()
        self.set_mode(LIST, groups=True)

    def refresh(self, playlist=None):
        playlist = playlist or self.playlist()
        if not playlist:
            self.add_playlist()
            return False
        self.found = None
        if self.section not in self.store.sections(playlist):
            self.section = core.LIVE
        self.expanded = playlist["id"]
        title = core.SECTION_TITLES[self.section]
        progress = xbmcgui.DialogProgress()
        progress.create(title, "Loading %s ..." % playlist["name"])
        try:
            data = self.store.fetch(playlist, self.section)
        except core.LiveTVError as exc:
            progress.close()
            xbmcgui.Dialog().ok(title, str(exc))
            self._fill_groups()
            return False
        except Exception as exc:
            progress.close()
            log("refresh failed: %r" % exc)
            xbmcgui.Dialog().ok(title, "Loading failed.")
            self._fill_groups()
            return False
        progress.close()
        self.epg_cache = {}
        self.query = ""
        self._fill_groups()
        what = {core.LIVE: "channels", core.VOD: "movies", core.SERIES: "series"}[self.section]
        notify("%d %s in %d groups" % (len(data["channels"]), what, len(data["groups"])))
        if self.section == core.LIVE:
            self._start_guide_download(force=True)
        return True

    # ---- playlists
    def use_playlist(self, playlist, reload=False):
        if self.playing:
            self.stop_playing()
        self.store.set_active(playlist["id"])
        self.found = None
        self.expanded = playlist["id"]
        self.section = core.LIVE
        self.query = ""
        self.epg_cache = {}
        self.setProperty("guide.status", "")
        if reload or not self.store.channels(playlist):
            self.refresh(playlist)
        else:
            self._fill_groups()
            self._start_guide_download()
        self.set_mode(LIST, groups=True)

    def toggle_playlist(self, playlist):
        """OK on a playlist name in the side panel: open it, or close it if it is already open."""
        if playlist is None:
            return
        if self.expanded == playlist["id"]:
            self.found = None
            self.section = core.LIVE
            self.expanded = None
            index = [i for i, r in enumerate(self._build_tree()) if r["kind"] == PL and r["id"] == playlist["id"]]
            self._fill_groups(index[0] if index else 0)
            self.set_mode(LIST, groups=True)
        elif self.playlist() and self.playlist()["id"] == playlist["id"]:
            self.expanded = playlist["id"]
            self._fill_groups()
            self.set_mode(LIST, groups=True)
        else:
            self.use_playlist(playlist)

    def playlists_menu(self):
        dialog = xbmcgui.Dialog()
        active = self.playlist()
        labels = []
        for playlist in self.store.playlists:
            kind = "Xtream Codes" if playlist.get("type") == "xtream" else "M3U"
            mark = "   (in use)" if active and playlist["id"] == active["id"] else ""
            labels.append("%s   -   %s%s" % (playlist["name"], kind, mark))
        labels.append("+ Add playlist")
        choice = dialog.select("Playlists", labels)
        if choice < 0:
            return
        if choice == len(self.store.playlists):
            self.add_playlist()
            return
        self.playlist_menu(self.store.playlists[choice])

    def playlist_menu(self, playlist):
        if playlist is None:
            return
        dialog = xbmcgui.Dialog()
        active = self.playlist()
        options = ["Use this playlist", "Reload", "Rename", "Remove"]
        if playlist.get("type") != "xtream":
            options.append("Set programme guide link (XMLTV)")
        action = dialog.select(playlist["name"], options)
        if action == 0:
            self.use_playlist(playlist)
        elif action == 1:
            self.use_playlist(playlist, reload=True)
        elif action == 2:
            name = dialog.input("Playlist name", playlist["name"], xbmcgui.INPUT_ALPHANUM)
            if name and name.strip():
                playlist["name"] = name.strip()
                self.store.save()
                self._fill_groups(self.gpos)
        elif action == 3:
            if dialog.yesno("Remove playlist", "Remove \"%s\" and its favourites?" % playlist["name"]):
                if active and playlist["id"] == active["id"] and self.playing:
                    self.stop_playing()
                self.store.remove(playlist["id"])
                self.found = None
                now_active = self.playlist()
                self.expanded = now_active["id"] if now_active else None
                self.query = ""
                self.section = core.LIVE
                self._fill_groups()
                self.set_mode(LIST, groups=True)
        elif action == 4:
            link = dialog.input("Programme guide link (leave empty to use the playlist's own)",
                                playlist.get("guide", ""), xbmcgui.INPUT_ALPHANUM)
            playlist["guide"] = (link or "").strip()
            self.store.save()
            if active and playlist["id"] == active["id"]:
                self._start_guide_download(force=True)

    def add_playlist(self):
        dialog = xbmcgui.Dialog()
        kind = dialog.select("Add playlist", ["Xtream Codes login", "M3U playlist link",
                                              "Type or paste it on your phone"])
        if kind < 0:
            return
        if kind == 2:
            self.add_from_phone()
            return
        if kind == 0:
            server = dialog.input("Server address (for example http://example.com:8080)", "", xbmcgui.INPUT_ALPHANUM)
            if not server:
                return
            parts = core.split_xtream_link(server)
            if parts:
                server, username, password = parts
            else:
                username = dialog.input("Username", "", xbmcgui.INPUT_ALPHANUM)
                if not username:
                    return
                password = dialog.input("Password", "", xbmcgui.INPUT_ALPHANUM)
                if not password:
                    return
            entry = {"type": "xtream", "server": core.normalize_server(server),
                     "username": username.strip(), "password": password.strip()}
        else:
            url = dialog.input("Playlist link (http://...)", "", xbmcgui.INPUT_ALPHANUM)
            if not url:
                return
            entry = {"type": "m3u", "url": url.strip()}
        default = "Playlist %d" % (len(self.store.playlists) + 1)
        name = dialog.input("Name for this playlist", default, xbmcgui.INPUT_ALPHANUM)
        entry["name"] = (name or default).strip() or default
        self._add_entry(entry)

    def _add_entry(self, entry):
        entry.setdefault("name", "Playlist %d" % (len(self.store.playlists) + 1))
        if self.playing:
            self.stop_playing()
        playlist = self.store.add(entry)
        self.expanded = playlist["id"]
        self.section = core.LIVE
        self.epg_cache = {}
        if not self.refresh(playlist):
            notify("Saved, but it could not be loaded.")
        self.set_mode(LIST, groups=True)

    def add_from_phone(self):
        """Show an address and a code; the playlist is typed or pasted on a phone on the same Wi-Fi."""
        import websetup
        server = websetup.SetupServer()
        port = server.start()
        address = "http://%s:%d" % (xbmc.getIPAddress(), port)
        progress = xbmcgui.DialogProgress()
        progress.create("Add playlist from your phone",
                        "On a phone on the same Wi-Fi, open  [B]%s[/B][CR]and enter code  [B]%s[/B][CR]Waiting ..."
                        % (address, server.code))
        monitor = xbmc.Monitor()
        try:
            while server.entry is None and not progress.iscanceled() and not monitor.waitForAbort(0.3):
                pass
        finally:
            server.stop()
            progress.close()
        if server.entry is not None:
            self._add_entry(dict(server.entry))

    def _phone_dialog(self, server, title, action):
        """Show the address and code and wait until the phone has done its part, or the dialog is cancelled."""
        port = server.start()
        progress = xbmcgui.DialogProgress()
        progress.create(title, "On a phone on the same Wi-Fi, open  [B]http://%s:%d[/B][CR]and enter code  [B]%s[/B]  to %s.[CR]Waiting ..."
                        % (xbmc.getIPAddress(), port, server.code, action))
        monitor = xbmc.Monitor()
        try:
            while (server.entry is None and not server.done and not progress.iscanceled()
                   and not monitor.waitForAbort(0.3)):
                pass
        finally:
            server.stop()
            progress.close()

    def backup_to_phone(self):
        import websetup
        if not self.store.playlists:
            notify("There is nothing to back up yet.")
            return
        server = websetup.SetupServer("backup", json.dumps(self.store.export()))
        self._phone_dialog(server, "Back up to your phone", "download the backup")
        if server.done:
            notify("Backup downloaded to your phone.")

    def restore_from_phone(self):
        import websetup
        server = websetup.SetupServer("restore")
        self._phone_dialog(server, "Restore from your phone", "send the backup")
        if server.entry is None:
            return
        playlists, _ = core.Store.check_backup(server.entry)
        if self.store.playlists and not xbmcgui.Dialog().yesno(
                "Restore", "Replace what is on this TV with the %d playlist(s) in the backup?" % len(playlists)):
            return
        if self.playing:
            self.stop_playing()
        count = self.store.restore(server.entry)
        self.found = None
        self.epg_cache = {}
        self.section = core.LIVE
        active = self.playlist()
        self.expanded = active["id"] if active else None
        notify("%d playlist(s) restored." % count)
        if active:
            self.use_playlist(active)

    # ---- settings
    BUFFERS = ((20, "Normal (20 MB)"), (64, "Large (64 MB)"), (128, "Very large (128 MB)"), (256, "Largest (256 MB)"))

    @staticmethod
    def _rpc(method, **params):
        try:
            reply = json.loads(xbmc.executeJSONRPC(json.dumps({"jsonrpc": "2.0", "id": 1, "method": method, "params": params})))
        except Exception as exc:
            log("rpc %s failed: %r" % (method, exc))
            return None
        return reply.get("result") if isinstance(reply, dict) else None

    def settings_menu(self):
        dialog = xbmcgui.Dialog()
        while True:
            preview = self.store.setting("preview", True)
            ext = self.store.setting("ext", "ts")
            got = self._rpc("Settings.GetSettingValue", setting="filecache.memorysize")
            size = got.get("value") if isinstance(got, dict) else None
            buffer_name = dict(self.BUFFERS).get(size, "%s MB" % size if size else "unknown")
            choice = dialog.select("Live TV settings", [
                "Playlists (use, reload, rename, remove)",
                "Add a playlist from your phone",
                "First OK on a channel:   %s" % ("preview beside the list" if preview else "full screen"),
                "Stream format:   %s" % ("MPEG-TS" if ext == "ts" else "HLS"),
                "Buffer size:   %s" % buffer_name,
                "Reload the programme guide",
                "Back up to your phone",
                "Restore from your phone"])
            if choice < 0:
                return
            if choice == 0:
                self.playlists_menu()
                return
            if choice == 1:
                self.add_from_phone()
                return
            if choice == 2:
                self.store.set_setting("preview", not preview)
            elif choice == 3:
                self.store.set_setting("ext", "m3u8" if ext == "ts" else "ts")
                notify("Used from the next channel you start.")
            elif choice == 4:
                pick = dialog.select("Buffer size", [name for _, name in self.BUFFERS])
                if pick >= 0:
                    done = self._rpc("Settings.SetSettingValue", setting="filecache.memorysize", value=self.BUFFERS[pick][0])
                    notify("Buffer set. Used from the next channel you start." if done else "The buffer could not be changed.")
            elif choice == 5:
                self.epg_cache = {}
                self._start_guide_download(force=True)
                self._fill_groups(self.gpos)
                notify("Programme guide reloading.")
                return
            elif choice == 6:
                self.backup_to_phone()
                return
            elif choice == 7:
                self.restore_from_phone()
                return

    # ------------------------------------------------------------------ programme guide
    def open_guide(self):
        if self.section != core.LIVE:
            notify("The guide is for live channels.")
            return
        rows = self.rows
        cursor = self.items().getSelectedPosition() if self.mode == LIST else -1
        if self.playing and self.mode == FULL:
            rows, cursor = self.playing["rows"], self.playing["idx"]
        if not rows:
            notify("Pick a group with channels first.")
            return
        now = time.time()
        with self.lock:
            self.g_rows = list(rows)
            self.g_row = min(max(cursor, 0), len(rows) - 1)
            self.g_top = max(0, min(self.g_row - 1, len(rows) - L.ROWS))
            self.g_t0 = int(now // L.SLOT_SEC) * L.SLOT_SEC
            self.g_time = now
            self.set_mode(GUIDE)
            self.render_guide()
        self._start_guide_download()

    def _programme_at(self, ch, when):
        listings = self.listings(ch)
        for prog in listings or ():
            if prog["start"] <= when < prog["stop"]:
                return prog
        return None

    def render_guide(self):
        t0, t1 = self.g_t0, self.g_t0 + L.SPAN_SEC
        now = time.time()
        scale = float(L.SLOT_W) / L.SLOT_SEC
        for i in range(L.SLOTS):
            self.ctl(L.time_id(i)).setLabel(clock(t0 + i * L.SLOT_SEC))
        line = self.ctl(L.C_NOWLINE)
        if t0 <= now < t1:
            line.setPosition(L.GRID_X + int((now - t0) * scale), L.GRID_Y - 8)
            line.setVisible(True)
        else:
            line.setVisible(False)
        wanted = []
        cursor_box = None
        for r in range(L.ROWS):
            idx = self.g_top + r
            ch = self.g_rows[idx] if idx < len(self.g_rows) else None
            self.ctl(L.row_id(r)).setVisible(ch is not None)
            boxes = []
            if ch is not None:
                self.ctl(L.row_name_id(r)).setLabel("%d   %s" % (idx + 1, ch["n"]))
                self.ctl(L.row_logo_id(r)).setImage(ch.get("l") or "")
                listings = self.listings(ch)
                if listings is None:
                    wanted.append(ch["k"])
                    boxes = [(t0, t1, "Loading ...")]
                else:
                    last = t0
                    for prog in listings:
                        if prog["stop"] <= t0 or prog["start"] >= t1:
                            continue
                        start, stop = max(prog["start"], t0), min(prog["stop"], t1)
                        if start - last >= 120:
                            boxes.append((last, start, ""))
                        boxes.append((start, stop, prog["title"]))
                        last = stop
                    if not boxes:
                        boxes = [(t0, t1, "No information")]
                    elif t1 - last >= 120:
                        boxes.append((last, t1, ""))
                boxes = boxes[:L.CELLS]
            y = L.GRID_Y + r * L.ROW_H
            for c in range(L.CELLS):
                group = self.ctl(L.cell_id(r, c))
                if c >= len(boxes):
                    group.setVisible(False)
                    continue
                start, stop, title = boxes[c]
                x = L.GRID_X + int((start - t0) * scale)
                width = max(int((stop - start) * scale) - 6, 8)
                group.setPosition(x, y)
                self.ctl(L.cell_bg_id(r, c)).setWidth(width)
                label = self.ctl(L.cell_label_id(r, c))
                label.setWidth(max(width - 28, 4))
                label.setLabel(title if width > 60 else "")
                group.setVisible(True)
                if idx == self.g_row and start <= self.g_time < stop:
                    cursor_box = (x, y, width)
        ring = self.ctl(L.C_CURSOR)
        if cursor_box is None:
            cursor_box = (L.GRID_X, L.GRID_Y + (self.g_row - self.g_top) * L.ROW_H, L.GRID_W - 6)
        ring.setPosition(cursor_box[0], cursor_box[1])
        ring.setWidth(cursor_box[2])
        ch = self.g_rows[self.g_row] if self.g_row < len(self.g_rows) else None
        prog = self._programme_at(ch, self.g_time) if ch else None
        self.setProperty("g.channel", ch["n"] if ch else "")
        self.setProperty("g.title", prog["title"] if prog else "")
        self.setProperty("g.time", span(prog) if prog else "")
        self.setProperty("g.desc", prog["desc"] if prog else "")
        self.setProperty("g.day", time.strftime("%A %d %B", time.localtime(t0)))
        playlist = self.playlist()
        if wanted and playlist and playlist.get("type") == "xtream":
            self.epg_queue = wanted

    def _guide_action(self, aid):
        if aid in A_BACK:
            self.set_mode(FULL if self.playing else LIST)
            return
        if aid == A_CONTEXT:
            self.guide_select()
            return
        if aid not in (A_LEFT, A_RIGHT, A_UP, A_DOWN, A_PAGE_UP, A_PAGE_DOWN, A_CH_UP, A_CH_DOWN):
            return
        with self.lock:
            count = len(self.g_rows)
            if aid in (A_UP, A_DOWN, A_PAGE_UP, A_PAGE_DOWN, A_CH_UP, A_CH_DOWN):
                step = {A_UP: -1, A_DOWN: 1, A_PAGE_UP: -L.ROWS, A_PAGE_DOWN: L.ROWS,
                        A_CH_UP: -L.ROWS, A_CH_DOWN: L.ROWS}[aid]
                self.g_row = min(max(self.g_row + step, 0), count - 1)
                if self.g_row < self.g_top:
                    self.g_top = self.g_row
                elif self.g_row >= self.g_top + L.ROWS:
                    self.g_top = self.g_row - L.ROWS + 1
            else:
                ch = self.g_rows[self.g_row]
                prog = self._programme_at(ch, self.g_time)
                floor = int(time.time() // L.SLOT_SEC) * L.SLOT_SEC
                if aid == A_RIGHT:
                    target = prog["stop"] if prog else self.g_time + L.SLOT_SEC
                    self.g_time = min(target + 1, floor + 36 * 3600)
                else:
                    target = (prog["start"] - 60) if prog else self.g_time - L.SLOT_SEC
                    self.g_time = max(target, floor)
                while self.g_time >= self.g_t0 + L.SPAN_SEC:
                    self.g_t0 += L.SLOT_SEC * 2
                while self.g_time < self.g_t0:
                    self.g_t0 -= L.SLOT_SEC * 2
                self.g_t0 = max(self.g_t0, floor)
            self.render_guide()

    def guide_select(self):
        if not self.g_rows:
            return
        rows, idx = self.g_rows, self.g_row
        if self.rows and idx < len(self.rows) and self.rows[idx]["k"] == rows[idx]["k"]:
            self.items().selectItem(idx)
            self.cpos = idx
        self.play_live(rows, idx)
