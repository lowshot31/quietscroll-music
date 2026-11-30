(function (root) {
  "use strict";
  const visible = element => {
    if (!element || element.hidden || element.getAttribute("aria-hidden") === "true") return false;
    const box = element.getBoundingClientRect();
    const style = getComputedStyle(element);
    return box.width > 0 && box.height > 0 && style.display !== "none" &&
      style.visibility !== "hidden" && style.opacity !== "0" &&
      box.bottom > 0 && box.top < innerHeight && box.right > 0 && box.left < innerWidth;
  };
  const firstVisible = (scope, selectors) => [...scope.querySelectorAll(selectors)].find(visible);
  function platform(host = location.hostname) {
    if (/^(www\.|m\.)?youtube\.com$/.test(host)) return "youtube";
    if (/^(www\.)?instagram\.com$/.test(host)) return "instagram";
    return null;
  }
  function clipURL(value, site = platform()) {
    if (typeof value !== "string" || !value.trim()) return null;
    try {
      const url = new URL(value, location.href);
      if (platform(url.hostname) !== site) return null;
      if (site === "youtube" && url.pathname === "/watch" && /^[\w-]+$/.test(url.searchParams.get("v") || "")) {
        return `${url.origin}/watch?v=${url.searchParams.get("v")}`;
      }
      const match = site === "youtube" ? url.pathname.match(/^\/shorts\/([\w-]+)/) :
        url.pathname.match(/^\/reels?\/([\w-]+)/);
      return match ? `${url.origin}/${site === "youtube" ? "shorts" : "reel"}/${match[1]}/` : null;
    } catch { return null; }
  }
  function video() {
    // Intersection area, rather than DOM order: feeds preload adjacent videos.
    const largest = [...document.querySelectorAll("video")].filter(visible).map(element => {
      const r = element.getBoundingClientRect();
      const width = Math.max(0, Math.min(r.right, innerWidth) - Math.max(r.left, 0));
      const height = Math.max(0, Math.min(r.bottom, innerHeight) - Math.max(r.top, 0));
      // Ignore subpixel slivers of the adjacent preloaded card (WebKit rounds vh).
      return { element, area: width > 1 && height > 1 ? width * height : 0 };
    }).filter(candidate => candidate.area > 0).sort((a, b) => b.area - a.area)[0]?.element;
    if (largest) return largest;
    // Mobile Shorts parks its one shared video above the viewport while unstarted
    // or paused, leaving the current poster in the visible carousel player slot.
    // Only that visible slot may supply a fallback, never a preloaded adjacent reel.
    if (platform() === "youtube" && inFeed("youtube")) {
      const slot = document.querySelector("#carousel-player-slot");
      if (visible(slot)) {
        const parked = slot.querySelector("#movie_player video");
        if (parked && visible(parked.closest("#movie_player")) &&
            getComputedStyle(parked).display !== "none" && getComputedStyle(parked).visibility !== "hidden") return parked;
      }
    }
    return null;
  }
  const container = (element, site) => site === "youtube" ?
    element.closest("ytd-reel-video-renderer, ytm-reel-item-renderer, ytm-shorts-lockup-view-model") :
    element.closest("article, [data-media-id]");
  function identity(element, site) {
    const scope = container(element, site);
    const localLink = scope?.querySelector(site === "youtube" ? "a[href*='/shorts/']" : "a[href*='/reel/'], a[href*='/reels/']");
    const url = !inFeed(site) ? clipURL(location.href, site) : clipURL(localLink?.href, site) || clipURL(location.href, site);
    const id = scope?.getAttribute("video-id") || scope?.getAttribute("data-media-id");
    const source = element.currentSrc || element.src;
    // A source is also required in the key: SPA feeds sometimes update URL late.
    return { key: `${site}:${id || url || "feed"}:${source}`, url };
  }
  function inFeed(site) {
    return site === "youtube" ? /^\/shorts(?:\/|$)/.test(location.pathname) :
      site === "instagram" && /^\/reels?(?:\/|$)/.test(location.pathname);
  }
  function playable(site) {
    return inFeed(site) || (site === "youtube" && location.pathname === "/watch" && Boolean(clipURL(location.href, site)));
  }
  function blocked(site) {
    if (document.hidden) return "background";
    if (document.querySelector("input:focus, textarea:focus, [contenteditable='true']:focus")) return "typing";
    const common = "[role='dialog'], [aria-modal='true']";
    // Mobile YouTube's ytm-bottom-sheet-renderer is also used for the always-visible menu trigger.
    // Its actual opened sheet is a [role=dialog] bottom-sheet-container, covered by `common`.
    const youtube = "ytd-engagement-panel-section-list-renderer[visibility='ENGAGEMENT_PANEL_VISIBILITY_EXPANDED'], ytm-engagement-panel, ytm-comment-section-renderer";
    if (firstVisible(document, common + (site === "youtube" ? `, ${youtube}` : ""))) return "panel";
    return null;
  }
  function adPlaying(site) {
    return site === "youtube" && Boolean(document.querySelector(".html5-video-player.ad-showing, .html5-video-player.ad-interrupting"));
  }
  function skipAd(site) {
    if (site !== "youtube") return false;
    const button = firstVisible(document, ".ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button");
    if (!button || button.disabled) return false;
    button.click();
    return true;
  }
  function move(direction, element, site) {
    const selectors = site === "youtube" ? (direction > 0 ?
      "#navigation-button-down button, button[aria-label='Next video'], button[aria-label='다음 동영상']" :
      "#navigation-button-up button, button[aria-label='Previous video'], button[aria-label='이전 동영상']") :
      (direction > 0 ? "button[aria-label='Next'], button[aria-label='다음']" :
        "button[aria-label='Previous'], button[aria-label='이전']");
    const button = firstVisible(document, selectors);
    if (button && !button.disabled) { button.click(); return true; }
    const current = container(element, site);
    const all = site === "youtube" ? [...document.querySelectorAll("ytd-reel-video-renderer, ytm-reel-item-renderer")] :
      [...document.querySelectorAll("article")].filter(node => node.querySelector("video"));
    const index = all.indexOf(current);
    if (index >= 0 && all[index + direction]) {
      all[index + direction].scrollIntoView({ behavior: "smooth", block: "center" });
      return true;
    }
    for (let parent = element.parentElement; parent; parent = parent.parentElement) {
      const overflow = getComputedStyle(parent).overflowY;
      if (/(auto|scroll)/.test(overflow) && parent.scrollHeight > parent.clientHeight + 10) {
        parent.scrollBy({ top: parent.clientHeight * direction, behavior: "smooth" });
        return true;
      }
    }
    if (document.documentElement.scrollHeight > innerHeight + 10) {
      window.scrollBy({ top: innerHeight * direction, behavior: "smooth" });
      return true;
    }
    return false;
  }
  root.QuietScrollSites = { platform, clipURL, video, identity, inFeed, playable, blocked, adPlaying, skipAd, move };
})(globalThis);
