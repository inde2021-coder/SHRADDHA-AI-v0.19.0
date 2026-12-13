"""Visible Instagram Web adapter for exact-count Reel likes.

Only Reels whose canonical link is visible in an article are eligible. The adapter
re-observes each exact Reel immediately before/after a Like and verifies the same
item changed from Like to Unlike. It never mass-likes, guesses coordinates, or
claims success from a toast alone.
"""
from __future__ import annotations

from urllib.parse import urlsplit


class InstagramWebAdapter:
    name = "instagram_web"
    capabilities = {"instagram.feed"}

    def __init__(self, page):
        if page is None:
            raise ValueError("active_browser_page_required")
        self.page = page

    def _require_origin(self):
        parsed = urlsplit(self.page.url)
        if parsed.scheme != "https" or parsed.hostname not in {"www.instagram.com", "instagram.com"}:
            raise PermissionError("Instagram must be open on its official HTTPS origin.")

    def _reels(self):
        articles = self.page.locator("article").filter(
            has=self.page.locator('a[href*="/reel/"]')
        )
        found, seen = [], set()
        for index in range(min(articles.count(), 100)):
            article = articles.nth(index)
            links = article.locator('a[href*="/reel/"]')
            if links.count() < 1:
                continue
            href = links.first.get_attribute("href")
            if not isinstance(href, str) or not href.startswith("/reel/"):
                continue
            canonical = href.split("?")[0].rstrip("/")
            if canonical in seen:
                continue
            seen.add(canonical)
            found.append((canonical, article))
        return found

    @staticmethod
    def _like_state(article):
        like = article.get_by_role("button", name="Like", exact=True)
        unlike = article.get_by_role("button", name="Unlike", exact=True)
        like_count, unlike_count = like.count(), unlike.count()
        if like_count == 1 and unlike_count == 0:
            return False, like
        if unlike_count == 1 and like_count == 0:
            return True, unlike
        raise LookupError("instagram_reel_like_state_not_unique")

    def observe(self, step):
        self._require_origin()
        if step.get("action") != "like_first_items":
            raise ValueError("unsupported_instagram_feed_action")
        count = step.get("arguments", {}).get("count")
        if type(count) is not int or not 1 <= count <= 10:
            raise ValueError("instagram_reel_count_out_of_range")
        reels = self._reels()
        if len(reels) < count:
            raise LookupError("not_enough_visible_reels_to_satisfy_exact_count")
        selected = reels[:count]
        states = []
        for href, article in selected:
            liked, _ = self._like_state(article)
            states.append({"href": href, "liked_before": liked})
        return {"origin": self.page.url, "items": states}

    def execute(self, step, observation):
        self._require_origin()
        expected = observation.get("items")
        if not isinstance(expected, list) or not expected:
            raise ValueError("missing_fresh_reel_observation")
        current = dict(self._reels())
        results = []
        for item in expected:
            href = item.get("href")
            article = current.get(href)
            if article is None:
                raise LookupError("reel_feed_changed_before_action")
            liked, like_button = self._like_state(article)
            if not liked:
                like_button.click(timeout=10000)
            # Re-resolve the same Reel after the UI transition.
            after = dict(self._reels()).get(href)
            if after is None:
                raise LookupError("reel_disappeared_after_like")
            liked_after, _ = self._like_state(after)
            results.append({"href": href, "liked": liked_after})
            if not liked_after:
                raise RuntimeError("instagram_like_postcondition_not_observed")
        return {"items": results}

    def verify(self, step, before, execution):
        self._require_origin()
        expected = before.get("items", [])
        actual = execution.get("items", []) if isinstance(execution, dict) else []
        if len(expected) != len(actual) or not expected:
            return False
        current = dict(self._reels())
        for prior, result in zip(expected, actual):
            href = prior.get("href")
            if result.get("href") != href or result.get("liked") is not True:
                return False
            article = current.get(href)
            if article is None:
                return False
            liked, _ = self._like_state(article)
            if not liked:
                return False
        return True
