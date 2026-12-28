#!/usr/bin/env python3
"""Rebuilds the web copies of the policies in docs/ from the app's asset files."""
import html
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
DOCS = [("privacy", "Privacy Policy"), ("terms", "Terms and Conditions"), ("location", "Location Data Policy"),
        ("analytics", "Cookie and Analytics Policy"), ("retention", "Data Retention Policy"),
        ("community", "Community Guidelines"), ("acceptable-use", "Acceptable Use Policy"),
        ("security", "Security and Data Breach Policy"), ("third-parties", "Third-Party Services"),
        ("copyright", "Copyright and Attribution")]
HEAD = ('<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">'
        '<title>{}</title><body style="font-family:sans-serif;max-width:42rem;margin:auto;padding:1rem;line-height:1.5"><h1>{}</h1>')
for key, title in DOCS:
    text = (ROOT / "app/src/main/assets/legal" / f"{key}.txt").read_text(encoding="utf-8")
    (ROOT / "docs" / f"{key}.html").write_text(
        HEAD.format(title, title) + f'<pre style="white-space:pre-wrap;font-family:inherit">{html.escape(text)}</pre></body></html>\n',
        encoding="utf-8")
