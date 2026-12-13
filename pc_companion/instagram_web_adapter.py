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
    capabilities = {"instagram.feed", "instagram.post", "instagram.profile", "instagram.share"}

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
        action = step.get("action")
        if action == "like_first_items":
            count = step.get("arguments", {}).get("count")
            if type(count) is not int or not 1 <= count <= 10:
                raise ValueError("instagram_reel_count_out_of_range")
            reels = self._reels()
            if len(reels) < count:
                raise LookupError("not_enough_visible_reels_to_satisfy_exact_count")
            states = []
            for href, article in reels[:count]:
                liked, _ = self._like_state(article)
                states.append({"href": href, "liked_before": liked})
            return {"origin": self.page.url, "items": states}
        if action == "follow":
            parsed = urlsplit(self.page.url)
            segments = [part for part in parsed.path.split("/") if part]
            if len(segments) != 1 or segments[0].casefold() != step.get("target", "").casefold():
                raise LookupError("instagram_profile_url_does_not_match_exact_target")
            follow = self.page.get_by_role("button", name="Follow", exact=True)
            following = self.page.get_by_role("button", name="Following", exact=True)
            if follow.count() == 1 and following.count() == 0:
                return {"url": self.page.url, "following_before": False}
            if following.count() == 1 and follow.count() == 0:
                return {"url": self.page.url, "following_before": True}
            raise LookupError("instagram_follow_state_not_unique")
        if action == "share":
            parsed = urlsplit(self.page.url)
            if not any(segment in parsed.path for segment in ("/p/", "/reel/")):
                raise LookupError("open_the_exact_instagram_post_first")
            recipient = step.get("arguments", {}).get("recipient")
            if not isinstance(recipient, str) or not recipient.strip() or len(recipient) > 120:
                raise ValueError("invalid_instagram_share_recipient")
            article = self._selected_post()
            share = article.get_by_role("button", name="Share", exact=True)
            if share.count() != 1 or not share.is_visible() or not share.is_enabled():
                raise LookupError("instagram_share_button_not_unique")
            return {
                "url": self.page.url,
                "recipient": recipient.strip(),
                "sent_count_before": self.page.get_by_text("Sent", exact=True).count(),
            }
        if action == "comment":
            parsed = urlsplit(self.page.url)
            if not any(segment in parsed.path for segment in ("/p/", "/reel/")):
                raise LookupError("open_the_exact_instagram_post_first")
            article = self._selected_post()
            comment = step.get("arguments", {}).get("text")
            if not isinstance(comment, str) or not comment.strip() or len(comment) > 1000:
                raise ValueError("invalid_instagram_comment")
            textbox = self._comment_box()
            post_button = self.page.get_by_role("button", name="Post", exact=True)
            if post_button.count() != 1 or not post_button.is_visible():
                raise LookupError("instagram_post_comment_button_not_unique")
            return {
                "url": self.page.url,
                "comment_count": article.get_by_text(comment, exact=True).count(),
                "textbox_visible": textbox.is_visible(),
            }
        raise ValueError("unsupported_instagram_action")

    def _selected_post(self):
        articles = self.page.locator("article")
        if articles.count() != 1:
            raise LookupError("instagram_selected_post_article_not_unique")
        return articles.nth(0)

    def _share_dialog(self):
        dialog = self.page.get_by_role("dialog")
        if dialog.count() != 1 or not dialog.is_visible():
            raise LookupError("instagram_share_dialog_not_unique_visible")
        return dialog

    def _share_search(self, dialog):
        for name in ("Search", "Search people", "Search..."):
            locator = dialog.get_by_role("textbox", name=name, exact=True)
            if locator.count() == 1 and locator.is_visible() and locator.is_enabled():
                return locator
        raise LookupError("instagram_share_search_not_unique_visible")

    def _comment_box(self):
        for name in ("Add a comment...", "Write a comment..."):
            locator = self.page.get_by_role("textbox", name=name, exact=True)
            if locator.count() == 1 and locator.is_visible() and locator.is_enabled():
                return locator
        raise LookupError("instagram_comment_box_not_unique_visible_and_enabled")

    def execute(self, step, observation):
        self._require_origin()
        action = step.get("action")
        if action == "like_first_items":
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
                after = dict(self._reels()).get(href)
                if after is None:
                    raise LookupError("reel_disappeared_after_like")
                liked_after, _ = self._like_state(after)
                results.append({"href": href, "liked": liked_after})
                if not liked_after:
                    raise RuntimeError("instagram_like_postcondition_not_observed")
            return {"items": results}
        if action == "follow":
            if observation.get("following_before") is False:
                button = self.page.get_by_role("button", name="Follow", exact=True)
                if button.count() != 1 or not button.is_visible() or not button.is_enabled():
                    raise LookupError("instagram_follow_button_not_unique")
                button.click(timeout=10000)
            following = self.page.get_by_role("button", name="Following", exact=True)
            return {"url": self.page.url, "following_after": following.count() == 1}
        if action == "share":
            article = self._selected_post()
            share = article.get_by_role("button", name="Share", exact=True)
            if share.count() != 1 or not share.is_visible() or not share.is_enabled():
                raise LookupError("instagram_share_button_not_unique")
            share.click(timeout=10000)
            dialog = self._share_dialog()
            recipient = step["arguments"]["recipient"].strip()
            search = self._share_search(dialog)
            search.fill(recipient, timeout=10000)
            result = dialog.get_by_text(recipient, exact=True)
            if result.count() != 1 or not result.is_visible():
                raise LookupError("instagram_share_recipient_not_unique")
            result.click(timeout=10000)
            send = dialog.get_by_role("button", name="Send", exact=True)
            if send.count() != 1 or not send.is_visible() or not send.is_enabled():
                raise LookupError("instagram_share_send_button_not_unique")
            send.click(timeout=10000)
            return {
                "url": self.page.url,
                "recipient": recipient,
                "sent_count_after": self.page.get_by_text("Sent", exact=True).count(),
                "dialog_count_after": self.page.get_by_role("dialog").count(),
            }
        if action == "comment":
            article = self._selected_post()
            comment = step["arguments"]["text"]
            textbox = self._comment_box()
            textbox.fill(comment, timeout=10000)
            if textbox.input_value(timeout=5000) != comment:
                raise RuntimeError("instagram_comment_text_did_not_match")
            post_button = self.page.get_by_role("button", name="Post", exact=True)
            if post_button.count() != 1 or not post_button.is_visible() or not post_button.is_enabled():
                raise LookupError("instagram_post_comment_button_not_unique")
            post_button.click(timeout=10000)
            return {
                "url": self.page.url,
                "comment_count_after": article.get_by_text(comment, exact=True).count(),
            }
        raise ValueError("unsupported_instagram_action")

    def verify(self, step, before, execution):
        self._require_origin()
        if not isinstance(execution, dict):
            return False
        action = step.get("action")
        if action == "like_first_items":
            expected = before.get("items", [])
            actual = execution.get("items", [])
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
        if action == "follow":
            return (
                execution.get("url") == self.page.url == before.get("url")
                and execution.get("following_after") is True
                and self.page.get_by_role("button", name="Following", exact=True).count() == 1
            )
        if action == "share":
            return (
                execution.get("url") == self.page.url == before.get("url")
                and execution.get("recipient") == before.get("recipient")
                and type(execution.get("sent_count_after")) is int
                and execution["sent_count_after"] > before.get("sent_count_before", 0)
                and execution.get("dialog_count_after") == 0
            )
        if action == "comment":
            if execution.get("url") != before.get("url") or self.page.url != before.get("url"):
                return False
            article = self._selected_post()
            return (
                type(execution.get("comment_count_after")) is int
                and execution["comment_count_after"] > before.get("comment_count", 0)
                and article.get_by_text(step["arguments"]["text"], exact=True).count()
                    >= execution["comment_count_after"]
            )
        return False
