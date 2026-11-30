/* Shared by the WKWebView player and the browser regression tests. No network I/O. */
(function (root) {
  "use strict";
  class PlaybackController {
    constructor() {
      this.auto = false;
      this.repeat = false;
      this.deadline = null;
      this.timerFinished = false;
      this.stopReason = null;
      this.clipLimit = 0;
      this.completedClips = 0;
      this.resetClip(null);
    }
    resetClip(key) {
      this.key = key;
      this.lastTime = null;
      this.lastObservedAt = null;
      this.forwardSamples = 0;
      this.pendingEnd = false;
      this.waitingForNavigation = false;
      this.repeat = false;
      this.countedCurrent = false;
    }
    setTimer(minutes, now) {
      this.deadline = minutes > 0 ? now + minutes * 60000 : null;
      this.timerFinished = false;
      this.stopReason = null;
    }
    setAuto(value) {
      this.auto = value;
      if (value) {
        if (this.timerFinished) { this.deadline = null; this.completedClips = 0; this.countedCurrent = false; }
        this.timerFinished = false;
        this.stopReason = null;
      }
    }
    setClipLimit(value, completed = 0) {
      this.clipLimit = [0, 1, 10, 20, 30, 50].includes(value) ? value : 0;
      this.completedClips = Number.isInteger(completed) ? Math.max(0, Math.min(completed, 10000)) : 0;
      this.timerFinished = false; this.stopReason = null;
      this.countedCurrent = false;
    }
    stop(reason) {
      this.auto = false; this.repeat = false; this.timerFinished = true;
      this.stopReason = reason; this.pendingEnd = false; this.waitingForNavigation = false;
      return { type: "stop" };
    }
    interrupted() {
      this.lastTime = null;
      this.lastObservedAt = null;
      this.forwardSamples = 0;
      this.pendingEnd = false;
    }
    navigationFailed() {
      this.waitingForNavigation = false;
      this.auto = false; // Never repeatedly scroll a page when the adapter is stale.
      this.pendingEnd = false;
    }
    observe(sample, now) {
      if (!sample || !sample.key) { this.interrupted(); return null; }
      if (sample.key !== this.key) this.resetClip(sample.key);
      if (this.waitingForNavigation || this.timerFinished) return null;
      if (sample.seeking || sample.live || !Number.isFinite(sample.duration) || sample.duration <= 0) {
        this.interrupted();
        return null;
      }
      const time = sample.time;
      if (!Number.isFinite(time) || time < 0) return null;
      const fresh = this.lastObservedAt !== null && now - this.lastObservedAt <= 1500;
      const moved = fresh && this.lastTime !== null && time > this.lastTime + 0.025;
      if (moved && !sample.paused) this.forwardSamples++;
      // `ended` never fires for a looping HTML video. Detect only an observed tail-to-head wrap.
      const wrapped = fresh && this.forwardSamples >= 2 &&
        this.lastTime >= Math.max(sample.duration * 0.9, sample.duration - 0.8) &&
        time < Math.min(1, sample.duration * 0.15) && this.lastTime - time > 0.5;
      const reachedEnd = sample.ended || wrapped;
      if (!fresh && !sample.ended) this.forwardSamples = 0;
      this.lastTime = time;
      this.lastObservedAt = now;
      if (reachedEnd) this.pendingEnd = true;
      if (sample.blocked || sample.seeking || !this.pendingEnd) return null;
      if (sample.paused && !sample.ended) return null;
      if (sample.countable !== false && !this.countedCurrent) {
        this.completedClips++; this.countedCurrent = true;
      }
      if (this.deadline !== null && now >= this.deadline) {
        return this.stop("timer");
      }
      if (sample.countable !== false && this.clipLimit > 0 && this.completedClips >= this.clipLimit) return this.stop("count");
      if (this.repeat) {
        this.interrupted();
        return { type: "restart" };
      }
      if (this.auto) {
        this.waitingForNavigation = true;
        this.pendingEnd = false;
        return { type: "next" };
      }
      return null;
    }
  }
  root.QuietScrollCore = { PlaybackController };
})(globalThis);
