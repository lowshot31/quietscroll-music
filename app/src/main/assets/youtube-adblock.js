/* QuietScroll's YouTube-only filter. Installed before page scripts, with no native bridge. */
(function (root) {
  'use strict';
  if (!/^(www\.|m\.)?youtube\.com$/.test(location.hostname) || root.QuietScrollAdBlock) return;
  const stats = { fieldsRemoved: 0, populatedFieldsRemoved: 0, skipClicks: 0, early: document.readyState === 'loading' };
  let enabled = root.__quietAdBlockEnabled === true;
  const adFields = ['playerAds', 'adPlacements', 'adSlots'];
  const parse = JSON.parse;
  const stringify = JSON.stringify;

  function player(value) {
    if (!value || typeof value !== 'object') return value;
    for (const field of adFields) {
      if (Object.prototype.hasOwnProperty.call(value, field)) {
        const data = value[field];
        if (Reflect.deleteProperty(value, field)) {
          stats.fieldsRemoved++;
          if (data && (Array.isArray(data) ? data.length > 0 : typeof data === 'object' ? Object.keys(data).length > 0 : true)) stats.populatedFieldsRemoved++;
        }
      }
    }
    return value;
  }
  function clean(value) {
    if (!enabled || !value || typeof value !== 'object') return value;
    // Traverse only known response envelopes; never rewrite video streams, login or entitlement state.
    player(value);
    if (Array.isArray(value)) {
      for (const item of value) if (item && typeof item === 'object') { player(item); envelope(item); }
    } else envelope(value);
    return value;
  }
  function envelope(value) {
    player(value.playerResponse);
    player(value.player);
    player(value.response?.playerResponse);
    player(value.endpoint?.watchEndpoint?.unserializedPrefetchData?.playerResponse);
    if (Array.isArray(value.entries)) {
      // Shorts ad cards have an explicit isAd marker. Preserve every ordinary entry and ordering.
      value.entries = value.entries.filter(entry => {
        if (entry?.command?.reelWatchEndpoint?.adClientParams?.isAd !== true) return true;
        stats.fieldsRemoved++; stats.populatedFieldsRemoved++;
        return false;
      });
    }
  }
  function parseClean(text, reviver) {
    return clean(Reflect.apply(parse, JSON, [text, reviver]));
  }
  JSON.parse = function (text, reviver) {
    const result = Reflect.apply(parse, this, arguments);
    // Most JSON parsing is unrelated to ads. Keep the common path cheap and untouched.
    if (!enabled || typeof text !== 'string' || !/"(?:playerAds|adPlacements|adSlots|adClientParams)"\s*:/.test(text)) return result;
    return clean(result);
  };
  function initial(name) {
    const descriptor = Object.getOwnPropertyDescriptor(root, name);
    if (descriptor && (!descriptor.configurable || descriptor.get || descriptor.set)) return;
    let current = clean(root[name]);
    Object.defineProperty(root, name, {
      configurable: true, enumerable: descriptor?.enumerable ?? true,
      get() { return current; },
      set(value) { current = clean(value); }
    });
  }
  initial('ytInitialPlayerResponse');
  initial('ytInitialData');

  function playerEndpoint(value) {
    try {
      const url = new URL(value, location.href);
      return /^(www\.|m\.)?youtube\.com$/.test(url.hostname) &&
        (/^\/youtubei\/v1\/(player|next|get_watch|reel\/reel_item_watch|reel\/reel_watch_sequence|navigation\/resolve_url)$/.test(url.pathname) ||
          /^\/(watch|playlist)$/.test(url.pathname));
    } catch { return false; }
  }
  // Response readers cover fetch while preserving the original Response status, URL, headers and stream.
  if (root.Response) {
    const json = Response.prototype.json;
    const text = Response.prototype.text;
    Response.prototype.json = async function () {
      const value = await Reflect.apply(json, this, arguments);
      return enabled && playerEndpoint(this.url) ? clean(value) : value;
    };
    Response.prototype.text = async function () {
      const value = await Reflect.apply(text, this, arguments);
      if (!enabled || !playerEndpoint(this.url)) return value;
      try { return stringify(parseClean(value)); } catch { return value; }
    };
  }
  // Some YouTube clients use XHR and cache its response getter.
  if (root.XMLHttpRequest) {
    const prototype = XMLHttpRequest.prototype;
    const open = prototype.open;
    const urls = new WeakMap();
    const cache = new WeakMap();
    prototype.open = function (method, url) {
      urls.set(this, String(url)); cache.delete(this);
      return Reflect.apply(open, this, arguments);
    };
    for (const property of ['response', 'responseText']) {
      const descriptor = Object.getOwnPropertyDescriptor(prototype, property);
      if (!descriptor?.get || !descriptor.configurable) continue;
      Object.defineProperty(prototype, property, { ...descriptor, get() {
        const value = descriptor.get.call(this);
        if (!enabled || this.readyState !== 4 || !playerEndpoint(urls.get(this))) return value;
        if (this.responseType === 'json') return clean(value);
        if (typeof value !== 'string') return value;
        const previous = cache.get(this);
        if (previous?.original === value) return previous.cleaned;
        try {
          const cleaned = stringify(parseClean(value));
          cache.set(this, { original: value, cleaned });
          return cleaned;
        } catch { return value; }
      } });
    }
  }

  let sheet;
  const selectors = 'ad-slot-renderer,ytd-ad-slot-renderer,ytm-ad-slot-renderer,ytm-promoted-video-renderer,ytm-rich-item-renderer:has(ad-slot-renderer),ytd-display-ad-renderer,ytd-promoted-sparkles-web-renderer,ytm-promoted-sparkles-web-renderer,.ytp-ad-overlay-container';
  function cosmetics() {
    if (!document.documentElement) return;
    if (!sheet) {
      sheet = document.createElement('style');
      sheet.id = 'quietscroll-ad-filter';
      sheet.textContent = `${selectors}{display:none!important}`;
    }
    if (enabled && !sheet.isConnected) document.documentElement.append(sheet);
    if (!enabled) sheet.remove();
  }
  let lastSkip = null;
  let lastSkipAt = 0;
  function skipVisibleAd() {
    if (!enabled || document.hidden) return;
    const player = document.querySelector('.html5-video-player.ad-showing,.html5-video-player.ad-interrupting');
    if (!player) return;
    const button = [...document.querySelectorAll('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button')]
      .find(element => element.getBoundingClientRect().width > 0 && getComputedStyle(element).visibility !== 'hidden' && !element.disabled);
    if (!button || (button === lastSkip && Date.now() - lastSkipAt < 1500)) return;
    lastSkip = button; lastSkipAt = Date.now(); stats.skipClicks++; button.click();
  }
  root.QuietScrollAdBlock = {
    configure(value) { enabled = value === true; cosmetics(); },
    get status() { return { enabled, ...stats }; }
  };
  cosmetics();
  document.addEventListener('DOMContentLoaded', cosmetics, { once: true });
  setInterval(() => { cosmetics(); skipVisibleAd(); }, 350);
})(globalThis);
