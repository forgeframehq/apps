# -*- coding: utf-8 -*-
"""Shared numbers for the guide grid: used by the window code and by the tool that writes the window XML."""

ROWS = 6                # channels shown at once in the guide
CELLS = 6               # programme boxes available per row
SLOTS = 5               # half-hour columns shown
SLOT_SEC = 1800
SLOT_W = 290
SPAN_SEC = SLOTS * SLOT_SEC
GRID_X = 420
GRID_W = SLOTS * SLOT_W
GRID_Y = 200
ROW_H = 96
CELL_H = 88
NAME_X = 60
NAME_W = 344

C_GROUPS = 100
C_CHANNELS = 300        # channel rows (live)
C_GRID = 310            # poster grid (movies, series)
# Second copies of the two lists. A new group is filled into the hidden copy and the two are swapped in one
# step (Window.Property(buf)), so an emptied list is never drawn: that empty frame was the blink.
C_CHANNELS_B = 301
C_GRID_B = 311
C_PLAYLISTS = 201
C_REFRESH = 202
C_GUIDE = 203
C_SEARCH = 204
C_LIVE = 211
C_MOVIES = 212
C_SERIES = 213
C_KEYS = 900            # invisible button that holds focus while watching / in the guide
C_OSD = (801, 802, 803, 804, 805)   # channels, guide, favourite, audio/subtitles, stop
C_PANE_BAR = 420        # progress bar in the info pane
PANE_BAR_W = 560
C_OSD_BAR = 820         # progress bar in the watching bar
OSD_BAR_W = 1000
C_NOWLINE = 1998
C_CURSOR = 1999


def time_id(i):
    return 950 + i


def row_id(r):
    return 960 + r


def row_logo_id(r):
    return 970 + r


def row_name_id(r):
    return 980 + r


def cell_id(r, c):
    return 1000 + r * 10 + c


def cell_bg_id(r, c):
    return 1100 + r * 10 + c


def cell_label_id(r, c):
    return 1200 + r * 10 + c
