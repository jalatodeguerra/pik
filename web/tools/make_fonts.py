#!/usr/bin/env python3
"""Cuts static, Latin-only instances out of the phone app's variable fonts (Outfit, Inter) for the web app, because
the browser text engine does not apply font variations. Needs: pip install fonttools brotli.
Run from the repository root: python3 web/tools/make_fonts.py"""
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer
from fontTools import subset

WEIGHTS = {"regular": 400, "medium": 500, "semibold": 600, "bold": 700}
UNICODES = (
    list(range(0x20, 0x7F)) + list(range(0xA0, 0x100)) +
    [0x131, 0x152, 0x153, 0x2013, 0x2014, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2026, 0x2039, 0x203A,
     0x20AC, 0x2190, 0x2191, 0x2192, 0x2193, 0x2212, 0x2713, 0x2261]
)
for family in ("outfit", "inter"):
    for name, wght in WEIGHTS.items():
        font = TTFont(f"app/src/main/res/font/{family}.ttf")
        axes = {a.axisTag: a for a in font["fvar"].axes}
        limits = {"wght": wght}
        if "opsz" in axes:
            limits["opsz"] = axes["opsz"].defaultValue
        font = instancer.instantiateVariableFont(font, limits)
        options = subset.Options()
        options.layout_features = ["kern", "liga", "calt", "tnum", "case"]
        options.notdef_outline = True
        sub = subset.Subsetter(options)
        sub.populate(unicodes=UNICODES)
        sub.subset(font)
        out = f"web/src/wasmJsMain/composeResources/font/{family}_{name}.ttf"
        font.save(out)
        print(out)
