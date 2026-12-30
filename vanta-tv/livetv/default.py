# -*- coding: utf-8 -*-
"""Live TV - entry point."""
import os
import sys

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

ADDON = xbmcaddon.Addon()
PATH = xbmcvfs.translatePath(ADDON.getAddonInfo("path"))
PROFILE = xbmcvfs.translatePath(ADDON.getAddonInfo("profile"))
sys.path.insert(0, os.path.join(PATH, "resources", "lib"))

import core  # noqa: E402
import ui    # noqa: E402


def main():
    home = xbmcgui.Window(10000)
    if home.getProperty("livetv.open") == "1":
        return                                   # already open (double press)
    home.setProperty("livetv.open", "1")
    window = None
    try:
        store = core.Store(PROFILE)
        window = ui.LiveTV("script-livetv-main.xml", PATH, "Default", "1080i")
        window.setup(store)
        window.doModal()
    except Exception as exc:
        xbmc.log("[Live TV] failed: %r" % exc, xbmc.LOGERROR)
        xbmcgui.Dialog().ok("Live TV", "Live TV could not start.")
    finally:
        if window is not None:
            window.alive = False
            del window
        home.clearProperty("livetv.open")


if __name__ == "__main__":
    main()
