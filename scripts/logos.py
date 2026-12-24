#!/usr/bin/env python3
"""Writes `app/src/main/assets/logos.tsv`, the logos of websites that come with the app.

They come with it because asking a server for them would tell it which sites are in the vault.
The desktop app has the same file. The logos are from https://simpleicons.org (CC0-1.0).

    npm pack simple-icons@16.41.0 && tar -xzf simple-icons-16.41.0.tgz
    scripts/logos.py package

Every line has the domains, the color and the outline on a square of 24, with tabs in between. The
outline is empty where only the color is known. Only domains that belong to the brand are in here,
because a logo on a false site would help the one who made it.
"""

import json
import re
import sys
import unicodedata
from pathlib import Path
from urllib.parse import urlparse

OUT = Path(__file__).parent.parent / "app/src/main/assets/logos.tsv"
LONGEST = 5000
SECOND_LEVEL = {"co", "com", "net", "org", "gov", "edu", "ac"}
# Everybody can have a site under these.
SHARED = {"github.io", "gitlab.io", "pages.dev", "web.app", "netlify.app", "vercel.app", "blogspot.com"}

GOOGLE = "com es de fr it pt nl pl ru co.uk co.jp co.kr com.tr com.br com.mx com.ar ca ch at be ie se".split()
EBAY = "es de fr it nl pl co.uk at ch ie ca com.au".split()
# Where the source of the logo does not say it.
MORE = {
    "google": [f"google.{it}" for it in GOOGLE],
    "gmail": ["gmail.com"],
    "youtube": ["youtube.com"],
    "ebay": ["ebay.com"] + [f"ebay.{it}" for it in EBAY],
    "x": ["x.com", "twitter.com"],
    "apple": ["apple.com"],
    "icloud": ["icloud.com"],
    "facebook": ["facebook.com"],
    "instagram": ["instagram.com"],
    "whatsapp": ["whatsapp.com"],
    "telegram": ["telegram.org"],
    "steam": ["steampowered.com", "steamcommunity.com"],
    "epicgames": ["epicgames.com"],
    "playstation": ["playstation.com"],
    "proton": ["proton.me"],
    "protonmail": ["protonmail.com"],
    "netflix": ["netflix.com"],
    "spotify": ["spotify.com"],
    "paypal": ["paypal.com"],
    "github": ["github.com"],
    "gitlab": ["gitlab.com"],
    "bitbucket": ["bitbucket.org"],
    "reddit": ["reddit.com"],
    "discord": ["discord.com"],
    "twitch": ["twitch.tv"],
    "tiktok": ["tiktok.com"],
    "pinterest": ["pinterest.com", "pinterest.es"],
    "snapchat": ["snapchat.com"],
    "dropbox": ["dropbox.com"],
    "zoom": ["zoom.us", "zoom.com"],
    "wikipedia": ["wikipedia.org"],
    "wordpress": ["wordpress.com", "wordpress.org"],
    "bookingdotcom": ["booking.com"],
    "airbnb": ["airbnb.com", "airbnb.es"],
    "uber": ["uber.com"],
    "claude": ["claude.ai"],
    "anthropic": ["anthropic.com"],
    "cloudflare": ["cloudflare.com"],
    "digitalocean": ["digitalocean.com"],
    "hetzner": ["hetzner.com", "hetzner.cloud"],
    "ovh": ["ovh.com", "ovhcloud.com"],
    "namecheap": ["namecheap.com"],
    "stackoverflow": ["stackoverflow.com"],
    "npm": ["npmjs.com"],
    "docker": ["docker.com"],
    "figma": ["figma.com"],
    "notion": ["notion.so", "notion.com"],
    "trello": ["trello.com"],
    "atlassian": ["atlassian.com", "atlassian.net"],
    "hbomax": ["hbomax.com"],
    "max": ["max.com"],
    "ikea": ["ikea.com"],
    "aliexpress": ["aliexpress.com"],
    "etsy": ["etsy.com"],
    "revolut": ["revolut.com"],
    "n26": ["n26.com"],
    "wise": ["wise.com"],
    "caixabank": ["caixabank.es", "caixabank.com"],
    "vodafone": ["vodafone.com", "vodafone.es", "vodafone.de", "vodafone.co.uk"],
    "orange": ["orange.com", "orange.es", "orange.fr"],
    "movistar": ["movistar.com", "movistar.es"],
    "glovo": ["glovoapp.com"],
    "ryanair": ["ryanair.com"],
    "duolingo": ["duolingo.com"],
    "strava": ["strava.com"],
    "huggingface": ["huggingface.co"],
    "homeassistant": ["home-assistant.io"],
    "mozilla": ["mozilla.org"],
    "firefoxbrowser": ["firefox.com"],
}
# Known by their color, but their owners do not want their logo in collections.
COLORS = {
    "FF9900": "amazon.com amazon.es amazon.de amazon.fr amazon.it amazon.nl amazon.pl amazon.co.uk "
    "amazon.co.jp amazon.com.tr amazon.com.br amazon.com.mx amazon.ca",
    "0078D4": "microsoft.com live.com outlook.com hotmail.com microsoftonline.com azure.com",
    "D83B01": "office.com",
    "0A66C2": "linkedin.com",
    "4A154B": "slack.com",
    "FA0F00": "adobe.com",
    "101010": "openai.com chatgpt.com",
    "E60012": "nintendo.com",
    "113CCF": "disneyplus.com",
    "6001D2": "yahoo.com",
    "EC0000": "santander.com bancosantander.es santander.co.uk",
    "FF6200": "ing.com ing.es ing.nl ing.de",
    "004481": "bbva.com bbva.es bbva.mx",
    "13C1AC": "wallapop.com",
}


def registrable(url):
    parts = (urlparse(url).hostname or "").split(".")
    size = 3 if len(parts) > 2 and len(parts[-1]) == 2 and parts[-2] in SECOND_LEVEL else 2
    return ".".join(parts[-size:])


def plain(text):
    text = unicodedata.normalize("NFKD", text).encode("ascii", "ignore").decode().lower()
    return re.sub(r"[^a-z0-9]", "", text)


def domains_of(icon):
    names = {icon["slug"], plain(icon["title"])}
    found = set(MORE.get(icon["slug"], []))
    for url in (icon["source"], icon.get("guidelines") or ""):
        domain = registrable(url)
        label = domain.split(".")[0].replace("-", "")
        whole = domain.replace("-", "").replace(".", "")
        if domain not in SHARED and (label in names or whole in names):
            found.add(domain)
    return found


NUMBER = r"[-+]?(?:\d*\.\d+|\d+\.?)(?:[eE][-+]?\d+)?"
# The kinds of numbers that a command takes: a coordinate, or for arcs also a size or a flag.
TAKES = {"M": "xy", "L": "xy", "H": "x", "V": "y", "C": "xyxyxy", "S": "xyxy", "Q": "xyxy", "T": "xy", "A": "nnnffxy"}


def absolute(outline):
    """The same outline without anything relative, and with spaces between all numbers.

    Android misreads the short form of arcs (`a1 1 0 00.5.5`) and what follows a closed part.
    """
    out, at, start = [], [0.0, 0.0], [0.0, 0.0]
    for command, rest in re.findall(r"([a-df-zA-DF-Z])([^a-df-zA-DF-Z]*)", outline):
        kind = command.upper()
        if kind == "Z":
            out.append("Z")
            at = list(start)
            continue
        while rest.strip(" ,\n"):
            values, end = [], list(at)
            for take in TAKES[kind]:
                found = re.match(r"[\s,]*(" + ("[01]" if take == "f" else NUMBER) + ")", rest)
                rest = rest[found.end() :]
                value = float(found[1])
                if take in "xy":
                    axis = "xy".index(take)
                    value += at[axis] if command.islower() else 0
                    end[axis] = value
                values.append(f"{round(value, 3) + 0:.3f}".rstrip("0").rstrip("."))
            out.append(kind + " ".join(values))
            at = end
            if kind == "M":
                start = list(at)
                kind = "L"
    return "".join(out)


def main():
    package = Path(sys.argv[1])
    icons = json.loads((package / "data/simple-icons.json").read_text())
    missing = set(MORE) - {icon["slug"] for icon in icons}
    lines, taken = [], set()
    # The ones named above first, so that nothing else takes their domains.
    for icon in sorted(icons, key=lambda it: (it["slug"] not in MORE, it["slug"])):
        domains = domains_of(icon) - taken
        svg = (package / f"icons/{icon['slug']}.svg").read_text()
        outline = re.search(r' d="([^"]+)"', svg).group(1)
        if not domains or len(outline) > LONGEST:
            continue
        taken |= domains
        lines.append("\t".join([",".join(sorted(domains)), icon["hex"].upper(), absolute(outline)]))
    for color, domains in COLORS.items():
        left = [it for it in domains.split() if it not in taken]
        lines.append("\t".join([",".join(left), color, ""]))
    OUT.parent.mkdir(exist_ok=True)
    OUT.write_text("\n".join(sorted(lines)) + "\n")
    print(f"{len(lines)} logos, {OUT.stat().st_size // 1024} KB, not in the collection: {sorted(missing)}")


main()
