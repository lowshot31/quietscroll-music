(function (root) {
  "use strict";
  if (root.QuietScrollPlayer) return;
  const controller = new root.QuietScrollCore.PlaybackController();
  const sites = root.QuietScrollSites;
  const site = sites.platform();
  if (!site) return;
  let speed = 1, adBlock = true, suspended = false, touching = false, nativePanel = false;
  let interactionUntil = 0, navigation = null, lastVideo = null, lastPayload = "";
  let message = "", holdAfterRestore = false, wasPlaying = false;
  let restorePending = false, configured = false;
  let loopSeekUntil = 0;
  let scrub = null;
  let delayMs = 0, queuedNext = null, startPending = false, resumePosition = null;
  let interactionSerial = 0, pointerStart = null;
  let resumeApplied = false, resumeCancelled = false, resumeToken = null;
  function cancelResume() {
    if (!resumePosition) return;
    resumeToken = resumePosition.token; resumePosition = null; resumeCancelled = true;
  }
  function releaseNext(resume = false) {
    const held = queuedNext; queuedNext = null;
    if (!held) return;
    controller.waitingForNavigation = false; controller.interrupted();
    if (resume && sites.video() === held.element && !suspended && held.playing) play(held.element);
  }
  function queueNext(element, identity, now) {
    if (delayMs === 0) { navigate(1, element); return; }
    queuedNext = { element, key: identity.key, remaining: delayMs, last: now,
      playing: !element.paused || element.ended };
    // Leave the site's loop flag intact: changing it can put YouTube's shared player
    // into ended-mode while its carousel is reusing that player for the next clip.
    element.pause();
    // Looping feeds have already wrapped. Keep their final frame visible during the delay.
    if (element.currentTime < element.duration * .5) element.currentTime = Math.max(0, element.duration - .05);
  }
  function canSeek(element) {
    return Boolean(element && sites.playable(site) && !suspended && !navigation && !restorePending &&
      Number.isFinite(element.duration) && element.duration > 0 && !sites.blocked(site) && !sites.adPlaying(site));
  }
  function beginSeek(element) {
    if (scrub || !canSeek(element)) return;
    cancelResume(); startPending = false;
    const playing = queuedNext?.playing || !element.paused;
    releaseNext(false);
    scrub = { element, key: sites.identity(element, site).key, playing };
    controller.interrupted();
    element.pause();
  }
  function finishSeek(fraction, cancel = false) {
    const held = scrub;
    scrub = null;
    controller.interrupted();
    interactionUntil = Date.now() + 700;
    if (!held || held.invalid || sites.video() !== held.element || sites.identity(held.element, site).key !== held.key) return;
    if (!canSeek(held.element)) return;
    if (!cancel && Number.isFinite(fraction)) {
      // Leave a small playable tail; dragging to 100% must not itself skip the clip.
      held.element.currentTime = Math.min(Math.max(0, fraction) * held.element.duration, Math.max(0, held.element.duration - 0.1));
    }
    if (held.playing) play(held.element);
  }
  const send = payload => {
    const encoded = JSON.stringify(payload);
    if (encoded === lastPayload) return;
    lastPayload = encoded;
    root.webkit?.messageHandlers?.quietScroll?.postMessage(payload);
  };
  function play(element) {
    const result = element?.play();
    if (result?.catch) result.catch(() => { message = "영상을 한 번 눌러 재생해 주세요"; });
  }
  function navigate(direction, element) {
    if (!element || navigation) return;
    controller.interrupted();
    const key = sites.identity(element, site).key;
    if (!sites.move(direction, element, site)) {
      controller.navigationFailed();
      message = "다음 영상을 찾지 못했어요. 직접 넘긴 뒤 자동 넘김을 다시 켜 주세요";
      return;
    }
    navigation = { key, started: Date.now(), restore: direction < 0 };
  }
  function tick() {
    if (!configured) return;
    const now = Date.now();
    const element = sites.video();
    if (element !== lastVideo) {
      if (lastVideo) lastVideo.removeEventListener("seeking", seeking);
      lastVideo = element;
      if (element) element.addEventListener("seeking", seeking);
    }
    let reason = suspended ? "background" : sites.blocked(site);
    if (!reason && nativePanel) reason = "controls";
    if (!reason && (touching || now < interactionUntil)) reason = "interaction";
    if (!reason && sites.adPlaying(site)) reason = "advertisement";
    const active = element && sites.playable(site);
    const feed = sites.inFeed(site);
    if (!feed) controller.auto = false;
    const identity = active ? sites.identity(element, site) : null;
    if (resumePosition && now - resumePosition.started > 12000 && !suspended) {
      cancelResume(); message = "이어볼 위치를 불러오지 못했어요. 재생을 눌러 주세요";
    }
    if (resumePosition && active && !reason) {
      element.pause(); controller.auto = false;
      if (canSeek(element) && identity?.url === resumePosition.url) {
        element.currentTime = Math.min(resumePosition.seconds, Math.max(0, element.duration - .1));
        resumeToken = resumePosition.token; resumePosition = null; resumeApplied = true; controller.interrupted();
        message = "이어서 보기 · 재생 또는 자동 스크롤을 눌러 주세요";
      }
    }
    if (startPending && active && feed && !reason && !resumePosition && Number.isFinite(element.duration) && element.duration > 0) {
      startPending = false; play(element);
    }
    if (scrub && (element !== scrub.element || identity?.key !== scrub.key)) {
      scrub.invalid = true;
      controller.interrupted();
    }
    if (scrub) reason = "scrubbing";
    if (navigation) {
      if (identity && identity.key !== navigation.key) {
        const restore = navigation.restore;
        navigation = null;
        controller.resetClip(identity.key);
        if (restore) { controller.auto = false; controller.repeat = true; }
        else if (controller.auto) startPending = true;
        message = "";
      } else if (now - navigation.started > 4000) {
        navigation = null;
        controller.navigationFailed();
        message = "화면 이동을 확인하지 못했어요. 자동 넘김을 멈췄습니다";
      }
    }
    if (identity && holdAfterRestore) {
      controller.resetClip(identity.key);
      controller.auto = false;
      controller.repeat = true;
      holdAfterRestore = false;
      restorePending = false;
      element.currentTime = 0;
      play(element);
    }
    if (queuedNext) {
      const held = queuedNext;
      if (element !== held.element || identity?.key !== held.key || !controller.auto || controller.repeat) releaseNext(false);
      else if (controller.deadline !== null && now >= controller.deadline && !reason) {
        releaseNext(false); controller.stop("timer"); element.pause();
      } else {
        if (!reason) held.remaining -= Math.max(0, Math.min(400, now - held.last));
        held.last = now;
        if (held.remaining <= 0 && !reason) { releaseNext(false); navigate(1, element); }
      }
    }
    if (active && !suspended && !navigation && !restorePending && !scrub && !resumePosition && !queuedNext) {
      if (adBlock && reason === "advertisement") sites.skipAd(site);
      if (!reason && element.playbackRate !== speed) element.playbackRate = speed;
      // Discard ad progress entirely: a short ad must never advance past the actual clip.
      const action = reason === "advertisement" ? (controller.interrupted(), null) : controller.observe({
        ...identity, time: element.currentTime, duration: element.duration,
        paused: element.paused, seeking: element.seeking && now >= loopSeekUntil, ended: element.ended,
        live: !Number.isFinite(element.duration), blocked: Boolean(reason), countable: feed
      }, now);
      if (action?.type === "next") queueNext(element, identity, now);
      if (action?.type === "restart") { element.currentTime = 0; play(element); }
      if (action?.type === "stop") {
        element.pause();
        if (element.loop && element.currentTime < element.duration * .5) element.currentTime = Math.max(0, element.duration - .05);
        message = controller.stopReason === "count" ? "설정한 영상 개수를 모두 시청했어요" : "설정한 시간이 지나 시청을 마쳤어요";
      }
    } else if (!active || suspended) controller.interrupted();
    const labels = { background: "잠시 멈춤", controls: "재생 설정 중 · 자동 넘김 대기", panel: "댓글·설명 읽는 동안 대기", typing: "입력하는 동안 대기",
      interaction: "화면을 조작하는 동안 대기", scrubbing: "재생 위치 선택 중", advertisement: "광고 재생 중 · 종료 감지 대기" };
    const login = /\/(accounts\/login|signin|challenge)(\/|$)/.test(location.pathname);
    const unavailable = [...document.querySelectorAll('.ytp-error-content-wrap,ytm-player-error-message-renderer')].some(e=>e.getBoundingClientRect().width>0);
    const waitingReason = reason || (login ? "login" : unavailable ? "unavailable" : !active ? "detecting" :
      !Number.isFinite(element.duration) || element.duration <= 0 || element.readyState < 2 ? "buffering" :
      queuedNext ? "delay" : element.paused ? "paused" : null);
    let status = message || labels[reason] || (login ? "로그인 후 영상을 열어 주세요" : unavailable ? "사이트에서 영상을 재생할 수 없어요" : navigation ? "다음 영상으로 이동 중" :
      queuedNext ? `${(Math.ceil(queuedNext.remaining / 100) / 10).toFixed(1)}초 후 다음 영상` :
      !active ? "시청할 영상을 열어 주세요" :
        !Number.isFinite(element.duration) || element.duration <= 0 ? "영상 길이를 기다리는 중" :
          controller.timerFinished ? controller.stopReason === "count" ? "설정한 영상 개수를 모두 시청했어요" : "시청을 마쳤어요" :
          element.paused ? "일시정지 중 · 재생을 눌러 주세요" : controller.repeat ? "이번 영상 반복 중" : !feed ? "일반 영상 · 자동 스크롤은 쇼츠·릴스 전용이에요" : controller.auto ? "영상 끝에서 자동 스크롤 중" : "자동 스크롤 꺼짐");
    send({ type: "state", site, status, auto: controller.auto, repeat: controller.repeat,
      timerFinished: controller.timerFinished, deadline: controller.deadline,
      remaining: controller.deadline ? Math.max(0, Math.ceil((controller.deadline - now) / 1000)) : null,
      active: Boolean(active), paused: element?.paused ?? true, muted: element?.muted ?? false, volume: element?.volume ?? 0, ended: element?.ended ?? false, blocked: Boolean(reason && reason !== "controls"),
      clipURL: identity?.url ?? null,
      canSeek: canSeek(element), scrubbing: Boolean(scrub),
      canAuto: Boolean(active && feed),
      feed, reason: waitingReason, autoState: !controller.auto ? "off" : waitingReason || navigation ? "waiting" : "running",
      delayMs, delayRemaining: queuedNext ? Math.max(0, queuedNext.remaining) : null,
      clipLimit: controller.clipLimit, completedClips: controller.completedClips, stopReason: controller.stopReason,
      interactionSerial,
      resuming: Boolean(resumePosition), resumeApplied, resumeCancelled, resumeToken,
      currentTime: active && Number.isFinite(element.currentTime) ? element.currentTime : 0,
      duration: active && Number.isFinite(element.duration) && element.duration > 0 ? element.duration : 0,
      // Never forward page text, credentials, cookie data or video source URLs.
      progress: active && Number.isFinite(element.duration) && element.duration > 0 ? element.currentTime / element.duration : 0
    });
  }
  function seeking() {
    // Native HTML loop emits `seeking` at the tail-to-head transition, but no `ended`.
    // Preserve those samples. Pointer-driven scrubbing still resets the detector.
    const now = Date.now();
    if (queuedNext || resumePosition) return;
    if (lastVideo?.loop && !touching && now >= interactionUntil &&
        controller.lastTime !== null && Number.isFinite(lastVideo.duration) &&
        controller.lastTime >= Math.max(lastVideo.duration * 0.9, lastVideo.duration - 0.8) &&
        lastVideo.currentTime < Math.min(1, lastVideo.duration * 0.15)) {
      loopSeekUntil = now + 500;
      return;
    }
    loopSeekUntil = 0;
    controller.interrupted();
    interactionUntil = now + 650;
  }
  function command(input) {
    if (!input || typeof input.type !== "string") return;
    const element = sites.video();
    message = "";
    switch (input.type) {
      case "configure":
        configured = true;
        controller.setAuto(Boolean(input.auto));
        controller.deadline = Number.isFinite(input.deadline) ? input.deadline : null;
        speed = [0.75, 1, 1.25, 1.5, 2].includes(input.speed) ? input.speed : 1;
        adBlock = Boolean(input.adBlock);
        suspended = Boolean(input.suspended);
        nativePanel = Boolean(input.panel);
        delayMs = [0, 500, 1000, 2000].includes(input.delayMs) ? input.delayMs : 0;
        controller.setClipLimit(input.clipLimit ?? 0, input.completedClips ?? 0);
        if (input.resumePosition && Number.isFinite(input.resumePosition.seconds) && input.resumePosition.seconds >= 0) {
          const url = sites.clipURL(input.resumePosition.url, site);
          if (url) { startPending = false; resumeApplied = false; resumeCancelled = false; resumePosition = { url, seconds: input.resumePosition.seconds, started: Date.now(), token: typeof input.resumePosition.token === "string" ? input.resumePosition.token.slice(0,128) : null }; element?.pause(); controller.auto = false; }
        }
        holdAfterRestore = Boolean(input.restore);
        break;
      case "auto":
        if (input.value && !sites.inFeed(site)) break;
        if (!input.value) releaseNext(true);
        controller.setAuto(Boolean(input.value));
        if (input.value) { controller.repeat = false; cancelResume(); startPending = true; }
        else startPending = false;
        break;
      case "delay":
        if ([0, 500, 1000, 2000].includes(input.value)) {
          delayMs = input.value;
          if (queuedNext) { queuedNext.remaining = delayMs; queuedNext.last = Date.now(); }
        }
        break;
      case "clipLimit": controller.setClipLimit(input.value); break;
      case "panel": nativePanel = Boolean(input.value); controller.interrupted(); break;
      case "seekBegin": beginSeek(element); break;
      case "seek":
        if (!Number.isFinite(input.fraction)) break;
        if (!scrub) beginSeek(element);
        finishSeek(input.fraction);
        break;
      case "seekCancel": finishSeek(null, true); break;
      case "repeat":
        const wasQueued = Boolean(queuedNext);
        releaseNext(false);
        if (element) controller.key = sites.identity(element, site).key;
        controller.repeat = Boolean(input.value);
        if (controller.repeat && (element?.ended || wasQueued)) { element.currentTime = 0; play(element); }
        break;
      case "speed": if ([0.75, 1, 1.25, 1.5, 2].includes(input.value)) speed = input.value; break;
      case "timer": controller.setTimer([0, 10, 20, 30, 60].includes(input.minutes) ? input.minutes : 0, Date.now()); break;
      case "adBlock": adBlock = Boolean(input.value); break;
      case "next":
      case "previous":
        releaseNext(false); cancelResume(); startPending = false;
        if (!sites.inFeed(site) || sites.blocked(site)) { message = "댓글·설명을 닫고 다시 눌러 주세요"; break; }
        controller.repeat = false;
        navigate(input.type === "next" ? 1 : -1, element);
        break;
      case "restorePending": restorePending = true; break;
      case "suspend":
        suspended = Boolean(input.value);
        if (suspended) { wasPlaying = Boolean(scrub?.playing || (element && !element.paused)); scrub = null; element?.pause(); controller.interrupted(); }
        else if (wasPlaying) { play(element); wasPlaying = false; }
        break;
      case "unmute":
        // Update YouTube's player state as well as the media element, so its
        // muted-autoplay initialization does not restore the old mute flag.
        if (site === "youtube") document.querySelector("#movie_player")?.unMute?.();
        if (element) { element.muted = false; element.volume = 1; }
        break;
      case "playPause":
        releaseNext(false); cancelResume(); startPending = false;
        if (element?.paused) { if (controller.timerFinished) { controller.deadline = null; controller.completedClips = 0; controller.countedCurrent = false; }; controller.timerFinished = false; controller.stopReason = null; play(element); }
        else element?.pause();
        break;
    }
    tick();
  }
  document.addEventListener("pointerdown", e => { cancelResume(); touching = true; pointerStart = {x:e.clientX,y:e.clientY,at:Date.now()}; }, { passive: true });
  const release = e => {
    if (e.type === "pointerup" && pointerStart) {
      const dx=e.clientX-pointerStart.x,dy=e.clientY-pointerStart.y,elapsed=Date.now()-pointerStart.at;
      const tap=elapsed<400&&Math.hypot(dx,dy)<12;
      const scroll=elapsed<2000&&Math.abs(dy)>24&&Math.abs(dy)>Math.abs(dx);
      if(tap||scroll)interactionSerial++;
    }
    pointerStart = null; touching = false; interactionUntil = Date.now() + 700; tick();
  };
  document.addEventListener("pointerup", release, { passive: true });
  document.addEventListener("pointercancel", release, { passive: true });
  document.addEventListener("visibilitychange", () => { touching = false; controller.interrupted(); tick(); });
  root.QuietScrollPlayer = { command, tick };
  send({ type: "ready", site });
  setInterval(tick, 200);
  tick();
})(globalThis);
