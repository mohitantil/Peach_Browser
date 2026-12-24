/**
 * Peach Browser — Background Playback Engine
 *
 * Keeps media playback active when minimized on streaming origins.
 */
(function initPeachBackgroundPlayback() {
    'use strict';

    if (window.__PEACH_BG_PLAYBACK_ACTIVE__) return;
    window.__PEACH_BG_PLAYBACK_ACTIVE__ = true;
    window.__PEACH_PAUSE_ALL_MEDIA__ = () => window.__PEACH_MEDIA_CONTROL__?.('pause');
    window.__PEACH_RESUME_ALL_MEDIA__ = () => window.__PEACH_MEDIA_CONTROL__?.('play');

    function enabled() {
        const config = window.__PEACH_CONFIG__;
        return config?.bgPlayActive ?? window.PeachNativeBridge?.isBackgroundPlayActive?.() ?? true;
    }
    // Only shield visibility changes during active streaming. Leave the site's
    // listeners, input focus and pause controls alone, including on idle pages.
    function keepPlaying() {
        return window.__PEACH_IS_MEDIA_ACTIVE__ === true && enabled();
    }
    for (const name of ['hidden', 'visibilityState', 'webkitHidden', 'webkitVisibilityState']) {
        const original = Object.getOwnPropertyDescriptor(Document.prototype, name);
        if (!original?.get) continue;
        try {
            Object.defineProperty(document, name, {
                configurable: true,
                get() {
                    if (!keepPlaying()) return original.get.call(document);
                    return name.endsWith('State') ? 'visible' : false;
                }
            });
        } catch (_) { }
    }
    for (const event of ['visibilitychange', 'webkitvisibilitychange']) {
        window.addEventListener(event, e => {
            if (keepPlaying()) e.stopImmediatePropagation();
        }, true);
    }
})();
