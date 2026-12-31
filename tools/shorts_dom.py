# SPDX-License-Identifier: Apache-2.0
"""Exercise the packaged mobile pivot selectors and the live opt-out flag in Firefox."""
from pathlib import Path
from playwright.sync_api import sync_playwright

sheet = Path("app/src/main/assets/extensions/ribat_shield/shorts.css")
cases = [
    ('class="pivot-shorts"', ''),
    ('', '<div class="pivot-shorts"></div>'),
    ('', '<a href="/shorts?feature=pivot"></a>'),
    ('', '<a href="/@channel/shorts"></a>'),
    ('', '<i icon-type="SHORTS"></i>'),
    ('', '<i data-icon="shorts"></i>'),
    ('aria-label="Shorts"', ''),
    ('', '<button aria-label="فيديوهات Shorts"></button>'),
    ('', '<button aria-label="فيديوهات قصيرة"></button>'),
]
with sync_playwright() as playwright:
    browser = playwright.firefox.launch(headless=True)
    page = browser.new_page(viewport={"width": 360, "height": 800})
    page.set_content("""<ytm-pivot-bar-renderer>
        <ytm-pivot-bar-item-renderer><a href="/">Home</a></ytm-pivot-bar-item-renderer>
        <ytm-pivot-bar-item-renderer><a href="/feed/subscriptions">Subscriptions</a></ytm-pivot-bar-item-renderer>
        <ytm-pivot-bar-item-renderer><a href="/feed/you">You</a></ytm-pivot-bar-item-renderer>
        </ytm-pivot-bar-renderer>""")
    page.add_style_tag(path=sheet)
    page.locator("ytm-pivot-bar-renderer").evaluate("(bar, html) => bar.insertAdjacentHTML('beforeend',html)",
        "".join(f"<ytm-pivot-bar-item-renderer {attr}>Shorts{child}</ytm-pivot-bar-item-renderer>"
                for attr, child in cases))
    for show in [False, True, False]:
        page.evaluate("show => document.documentElement.toggleAttribute('data-ribat-show-shorts', show)", show)
        flags = page.locator("ytm-pivot-bar-item-renderer").evaluate_all(
            "items => items.map(item => getComputedStyle(item).display !== 'none')")
        assert flags == [True] * 3 + [show] * len(cases), flags
    print(f"Firefox: {len(cases)} dynamic Shorts variants hidden, restored and hidden again. Home, Subscriptions and You visible.")
    browser.close()
