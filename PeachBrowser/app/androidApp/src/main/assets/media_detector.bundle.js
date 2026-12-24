/**
 * Peach Browser - Real-Time Media Output Detector & Remote Playback Controller
 */
(function () {
    'use strict';
    if (window.__PEACH_MEDIA_DETECTOR_LOADED__) return;
    window.__PEACH_MEDIA_DETECTOR_LOADED__ = true;

    window.__PEACH_IS_MEDIA_ACTIVE__ = false;
    var lastReportedState = null;
    var lastMetadataSignature = '';
    var pauseDebounceTimer = null;
    var actionHandlers = {};
    let childPlayer = null;
    const commands = new Set(['interrupt', 'interruptIfPaused', 'resume', 'cancel', 'pause', 'play', 'next', 'previous']);

    // A cross-origin embed owns its own media elements. Relay controls along the
    // playing frame chain only. Never forward metadata or URLs across origins.
    window.addEventListener('message', event => {
        if (!event.isTrusted || !event.source || !event.data) return;
        const { peachMediaCommand, peachMediaPlaying } = event.data;
        if (window !== window.top && event.source === window.parent && commands.has(peachMediaCommand)) {
            window.__PEACH_MEDIA_CONTROL__(peachMediaCommand);
        } else if (typeof peachMediaPlaying === 'boolean') {
            if (![...document.querySelectorAll('iframe')].some(f => f.contentWindow === event.source)) return;
            if (peachMediaPlaying) {
                childPlayer = event.source;
                notifyNative(true);
            } else if (childPlayer === event.source && !current()) {
                notifyNative(false);
            }
        }
    });

    try {
        if (navigator.mediaSession && typeof navigator.mediaSession.setActionHandler === 'function') {
            var origSetActionHandler = navigator.mediaSession.setActionHandler.bind(navigator.mediaSession);
            navigator.mediaSession.setActionHandler = function (action, handler) {
                if (typeof handler === 'function') {
                    actionHandlers[action] = handler;
                } else {
                    delete actionHandlers[action];
                }
                return origSetActionHandler(action, handler);
            };
        }
    } catch (e) { }

    function extractMetadata(isPlaying) {
        var title = document.title || '';
        var artist = location.hostname || '';

        try {
            if (navigator.mediaSession && navigator.mediaSession.metadata) {
                var meta = navigator.mediaSession.metadata;
                if (meta.title) title = meta.title;
                if (meta.artist) artist = meta.artist;
            }
        } catch (e) { }

        var sig = title + '|' + artist + '|' + isPlaying;
        if (sig !== lastMetadataSignature) {
            lastMetadataSignature = sig;
            try {
                if (window.PeachNativeBridge && typeof window.PeachNativeBridge.onMediaMetadataUpdated === 'function') {
                    window.PeachNativeBridge.onMediaMetadataUpdated(title.slice(0, 160), artist.slice(0, 100), "", isPlaying);
                }
            } catch (e) { }
        }
    }

    function notifyNative(isPlaying) {
        if (pauseDebounceTimer) {
            clearTimeout(pauseDebounceTimer);
            pauseDebounceTimer = null;
        }
        if (window === window.top) extractMetadata(isPlaying);
        if (lastReportedState === isPlaying) {
            return;
        }
        lastReportedState = isPlaying;
        window.__PEACH_IS_MEDIA_ACTIVE__ = isPlaying;
        if (window !== window.top) {
            window.parent.postMessage({ peachMediaPlaying: isPlaying }, '*');
            return;
        }

        try {
            if (window.PeachNativeBridge && typeof window.PeachNativeBridge.onMediaStateChanged === 'function') {
                window.PeachNativeBridge.onMediaStateChanged(isPlaying);
            }
        } catch (e) { }

        try {
            if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.peachMedia) {
                window.webkit.messageHandlers.peachMedia.postMessage({ isPlaying: isPlaying });
            }
        } catch (e) { }
    }

    let lastPlaying = null;
    let interrupted = null;
    let lastGesture = -Infinity;

    function audible(el) {
        return !el.paused && !el.ended && !el.muted && el.volume > 0 && el.readyState >= 2;
    }

    function current() {
        if (lastPlaying?.isConnected && audible(lastPlaying)) return lastPlaying;
        for (const el of document.querySelectorAll('video, audio')) {
            if (audible(el)) return el;
        }
        return null;
    }

    function evaluate() {
        const playing = current();
        if (playing) {
            childPlayer = null;
            lastPlaying = playing;
            notifyNative(true);
        } else if (!childPlayer && lastReportedState && !pauseDebounceTimer) {
            // Bridge short buffering gaps. Chromium or WebKit may pause the player
            // just before the OS interruption notification reaches the app.
            pauseDebounceTimer = setTimeout(() => {
                pauseDebounceTimer = null;
                if (!current()) notifyNative(false);
            }, 1200);
        }
    }

    function play(el) {
        if (!el || !el.isConnected || el.ended) return;
        window.__PEACH_EXTERNAL_PAUSED__ = false;
        try { el.play()?.catch(() => evaluate()); } catch (_) { evaluate(); }
    }

    // Keep the exact element and source. A new page, track, manual control, sleep
    // timer or a denied OS resume recommendation invalidates the pending resume.
    window.__PEACH_MEDIA_CONTROL__ = function (action) {
        if (childPlayer && !childPlayer.closed && commands.has(action)) {
            childPlayer.postMessage({ peachMediaCommand: action }, '*');
            return true;
        }
        if (action === 'interrupt' || action === 'interruptIfPaused') {
            if (interrupted) return true;
            const live = current();
            if (action === 'interruptIfPaused' && !lastPlaying?.paused) return false;
            const el = live || lastPlaying;
            if (!el || el.ended || !el.isConnected || el.muted || el.volume === 0 ||
                window.__PEACH_EXTERNAL_PAUSED__ ||
                (!live && (!lastReportedState || performance.now() - lastGesture < 700))) return false;
            interrupted = { el, src: el.currentSrc, url: location.href, stream: el.srcObject };
            el.pause();
            notifyNative(false);
            return true;
        }
        const saved = interrupted;
        interrupted = null;
        if (action === 'cancel') return;
        if (action === 'resume') {
            if (saved && saved.el.paused && !saved.el.muted && saved.el.volume > 0 &&
                saved.src === saved.el.currentSrc && saved.stream === saved.el.srcObject && saved.url === location.href &&
                !window.__PEACH_EXTERNAL_PAUSED__ && !current()) play(saved.el);
            return;
        }
        const el = current() || lastPlaying;
        window.__PEACH_EXTERNAL_PAUSED__ = action === 'pause';
        const handler = actionHandlers[action === 'next' || action === 'previous' ? action + 'track' : action];
        if (handler) {
            try { handler(); if (action !== 'pause') return; } catch (_) { }
        }
        if (action === 'pause') {
            document.querySelectorAll('video, audio').forEach(m => m.pause());
            notifyNative(false);
        } else if (action === 'play') {
            play(el);
        } else if (action === 'next' || action === 'previous') {
            const next = action === 'next';
            const button = document.querySelector(next
                ? '.ytp-next-button, .next-button, [aria-label*="Next"]'
                : '.ytp-prev-button, .previous-button, [aria-label*="Previous"]');
            if (button && (next || !el || el.currentTime < 5)) button.click();
            else if (el && isFinite(el.duration)) el.currentTime = Math.max(0, Math.min(el.duration, el.currentTime + (next ? 10 : -10)));
        }
    };

    for (const event of ['pointerdown', 'keydown']) {
        document.addEventListener(event, e => {
            if (e.isTrusted) lastGesture = performance.now();
        }, true);
    }
    for (const event of ['play', 'playing', 'pause', 'ended', 'emptied', 'volumechange', 'loadedmetadata']) {
        document.addEventListener(event, e => {
            const el = e.target;
            if (el.tagName !== 'VIDEO' && el.tagName !== 'AUDIO') return;
            if (event === 'play' || event === 'playing') {
                if (!el.paused) {
                    if (interrupted?.el === el && interrupted.src === el.currentSrc &&
                        interrupted.url === location.href && interrupted.stream === el.srcObject &&
                        performance.now() - lastGesture > 700) {
                        el.pause();
                        return;
                    }
                    if (audible(el)) {
                        interrupted = null;
                        lastPlaying = el;
                        window.__PEACH_EXTERNAL_PAUSED__ = false;
                    }
                }
            } else if (event === 'ended' || event === 'emptied') {
                if (interrupted?.el === el) interrupted = null;
                if (lastPlaying === el) lastPlaying = null;
            }
            evaluate();
        }, true);
    }
    window.addEventListener('pagehide', () => {
        interrupted = null;
        if (lastReportedState) notifyNative(false);
    });
    window.addEventListener('pageshow', evaluate);
    evaluate();
})();
