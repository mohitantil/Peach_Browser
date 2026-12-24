/**
 * Peach Browser — Privacy Shield & Ad Filtering Engine
 */
(function initPeachShield() {
    'use strict';

    if (window.__PEACH_SHIELD_ACTIVE__) return;

    let currentHost = '';
    try {
        currentHost = (location.hostname || '').toLowerCase();
        if (!currentHost && window.top && window.top.location) {
            currentHost = (window.top.location.hostname || '').toLowerCase();
        }
    } catch (e) { }

    if (!currentHost) return;

    const authChallengeHosts = [
        'accounts.google.com', 'appleid.apple.com', 'login.microsoftonline.com', 'login.live.com',
        'auth0.com', 'okta.com', 'clerk.com', 'clerk.accounts.dev', 'challenges.cloudflare.com'
    ];

    if (authChallengeHosts.some(d => currentHost === d || currentHost.endsWith('.' + d))) {
        return;
    }

    try {
        if (window.PeachNativeBridge && typeof window.PeachNativeBridge.isShieldActive === 'function') {
            if (!window.PeachNativeBridge.isShieldActive(currentHost)) {
                return;
            }
        } else if (window.__PEACH_CONFIG__) {
            if (window.__PEACH_CONFIG__.isSiteException === true || window.__PEACH_CONFIG__.shieldActive === false) {
                return;
            }
        }
    } catch (e) { }

    window.__PEACH_SHIELD_ACTIVE__ = true;

    const isYouTubeDomain = (
        currentHost === 'youtube.com' ||
        currentHost === 'youtube-nocookie.com' || currentHost.endsWith('.youtube-nocookie.com') ||
        currentHost.endsWith('.youtube.com')
    );

    const GENERIC_AD_SELECTORS = [
        'ins.adsbygoogle',
        '[id^="google_ads_iframe"]',
        '[id^="div-gpt-ad"]',
        'iframe[src*="doubleclick.net"]',
        'iframe[src*="googlesyndication.com"]',
        'iframe[src*="googleadservices.com"]',
        '.trc_related_container',
        '.OUTBRAIN',
        '[data-widget-type="taboola"]',
        '[id^="taboola-"]',
        '[data-text-ad]',
        '.promoted-tweet',
        '[data-ad-id]',
        '[data-ad-impressions]'
    ];

    const YOUTUBE_AD_SELECTORS = [
        'ytd-ad-slot-renderer',
        'ytd-in-feed-ad-layout-renderer',
        'ytd-action-companion-ad-renderer',
        'ytd-promoted-sparkles-web-renderer',
        'ytd-display-ad-renderer',
        'ytd-promoted-video-renderer',
        'ytd-compact-promoted-video-renderer',
        'ytd-compact-promoted-item-renderer',
        'ytd-banner-promo-renderer',
        'ytd-statement-banner-renderer',
        'ytd-mealbar-promo-renderer',
        'ytmusic-mealbar-promo-renderer',
        '#masthead-ad',
        '#player-ads',
        'ytd-rich-item-renderer:has(ytd-ad-slot-renderer)',
        'ytd-rich-item-renderer:has([aria-label*="Sponsored" i])',
        'ytd-compact-video-renderer:has([aria-label*="Sponsored" i])',
        'ytd-video-renderer:has([aria-label*="Sponsored" i])',
        'ytd-reel-shelf-renderer:has([aria-label*="Sponsored" i])',
        'ytm-promoted-sparkles-web-renderer',
        'ytm-promoted-sparkles-text-search-renderer',
        'ytm-companion-ad-renderer',
        'ytm-single-item-companion-ad-renderer',
        'ytm-ad-slot-renderer',
        'ytm-in-feed-ad-layout-renderer',
        'ytm-promoted-item-renderer',
        'ytm-compact-promoted-item-renderer',
        'ytm-compact-promoted-video-renderer',
        'ytm-promoted-video-renderer',
        'ytm-statement-banner-renderer',
        'ytm-banner-promo-renderer',
        'ytm-mealbar-promo-renderer',
        'ytm-paid-content-overlay-renderer',
        'ytm-reel-shelf-renderer:has([aria-label*="Sponsored" i])',
        'ytm-video-with-context-renderer:has([aria-label*="Sponsored" i])',
        'ytm-compact-video-renderer:has([aria-label*="Sponsored" i])',
        'ytm-item-section-renderer:has(.ad-badge)',
        'ytm-shelf-renderer:has(.ad-badge)',
        '.ad-badge',
        '.ytm-badge-and-byline-item-byline:has(.ad-badge)',
        '.sparkles-light-cta',
        '.companion-ad-container'
    ];

    const ACTIVE_SELECTORS = isYouTubeDomain
        ? YOUTUBE_AD_SELECTORS
        : GENERIC_AD_SELECTORS;

    // CSS already covers newly inserted nodes. Keep unsupported :has() rules isolated.
    function injectCosmeticCSS() {
        const style = document.createElement('style');
        style.id = 'peach-shield-css';
        style.textContent = ACTIVE_SELECTORS.map(s => s + '{display:none!important}').join('\n');
        (document.head || document.documentElement).appendChild(style);
    }
    if (document.head || document.documentElement) injectCosmeticCSS();
    else document.addEventListener('DOMContentLoaded', injectCosmeticCSS, { once: true });

    if (!isYouTubeDomain) return;

    // Keep stream manifests, adaptive URLs, playback tracking and non-ad interstitials intact.
    // Only touch known player envelopes, including watch playlist and Shorts responses.
    function cleanPlayer(data) {
        if (!data || typeof data !== 'object') return data;
        if (Array.isArray(data)) {
            for (const entry of data) {
                if (entry && entry.playerResponse) cleanPlayer(entry.playerResponse);
            }
            return data;
        }
        for (const key of ['adPlacements', 'adSlots', 'playerAds', 'adBreaks']) {
            if (Array.isArray(data[key]) && data[key].length) data[key] = [];
        }
        for (const key of ['adBreakHeartbeatParams', 'adBreakParams', 'adBreakResponse']) {
            if (Object.prototype.hasOwnProperty.call(data, key)) delete data[key];
        }
        if (data.playerConfig) delete data.playerConfig.adPlacementConfig;
        if (data.playerResponse) cleanPlayer(data.playerResponse);
        if (data.raw_player_response) cleanPlayer(data.raw_player_response);
        if (data.embedded_player_response) cleanPlayer(data.embedded_player_response);
        if (data.args?.raw_player_response) cleanPlayer(data.args.raw_player_response);
        if (data.reelWatchSequenceResponse) cleanPlayer(data.reelWatchSequenceResponse);
        return data;
    }

    function filter(data) {
        if (window.__PEACH_CONFIG__?.shieldActive === false) return data;
        try { return cleanPlayer(data); } catch (_) { return data; }
    }

    // Inline boot data can arrive before any fetch, or already exist on older WebViews.
    try {
        let initial = filter(window.ytInitialPlayerResponse);
        Object.defineProperty(window, 'ytInitialPlayerResponse', {
            configurable: true, enumerable: true,
            get() { return initial; },
            set(value) { initial = filter(value); }
        });
    } catch (_) { }

    // Filter at consumption time so native responses keep their headers, URL and streams.
    // This also covers serialized player_response strings and XSSI-prefixed responses
    // after the site has removed the prefix.
    const parse = JSON.parse;
    JSON.parse = function (text, reviver) {
        const value = parse.apply(this, arguments);
        if (!value || typeof value !== 'object' || reviver) return value;
        // Check root keys in constant time instead of scanning the serialized payload.
        if (value.adPlacements || value.adSlots || value.playerAds || value.adBreaks ||
            value.adBreakHeartbeatParams || value.adBreakResponse || value.adBreakParams ||
            value.playerConfig?.adPlacementConfig || value.playerResponse ||
            value.raw_player_response || value.embedded_player_response ||
            value.args?.raw_player_response || value.reelWatchSequenceResponse ||
            (Array.isArray(value) && value.length <= 32)) return filter(value);
        return value;
    };

    const playerEndpoint = /\/youtubei\/v1\/(?:player|next|reel\/reel_item_watch|watch_playlist|ad_break)(?:[/?#]|$)/;
    if (window.Response) {
        const read = Response.prototype.json;
        Response.prototype.json = function () {
            const result = read.apply(this, arguments);
            return playerEndpoint.test(this.url) ? result.then(filter) : result;
        };
    }
    if (window.XMLHttpRequest) {
        const proto = XMLHttpRequest.prototype;
        const response = Object.getOwnPropertyDescriptor(proto, 'response');
        if (response?.configurable && response.get) {
            Object.defineProperty(proto, 'response', {
                ...response,
                get() {
                    const value = response.get.call(this);
                    return this.responseType === 'json' && playerEndpoint.test(this.responseURL)
                        ? filter(value) : value;
                }
            });
        }
    }

    // Fallback for late ad breaks. Only use the player's own skip action or an
    // enabled visible skip button. Never hide the player, seek, mute or set speed.
    const skipSelector = [
        '.ytp-ad-skip-button', '.ytp-ad-skip-button-modern', '.ytp-skip-ad-button',
        '.videoAdUiSkipButton', '.ytp-ad-skip-button-slot button',
        '.ytm-ad-skip-button', '.ytp-ad-skip-button-container button'
    ].join(',');
    const watched = new WeakSet();
    function watch(player) {
        if (!player || watched.has(player)) return;
        watched.add(player);
        let active = false;
        let clicked = null;
        const buttons = new MutationObserver(skip);
        function skip() {
            if (window.__PEACH_CONFIG__?.shieldActive === false) return;
            const ad = player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting');
            if (!ad) {
                buttons.disconnect();
                active = false;
                clicked = null;
                return;
            }
            if (!active) {
                active = true;
                buttons.observe(player, {
                    subtree: true, childList: true, attributes: true,
                    attributeFilter: ['disabled', 'aria-disabled', 'hidden', 'class', 'style']
                });
                try { player.skipAd?.(); } catch (_) { }
            }
            for (const button of player.querySelectorAll(skipSelector)) {
                if (button.disabled || button.getAttribute('aria-disabled') === 'true' ||
                    !button.getClientRects().length || getComputedStyle(button).visibility === 'hidden') continue;
                if (clicked !== button) {
                    clicked = button;
                    button.click();
                }
                return;
            }
            clicked = null;
        }
        new MutationObserver(skip).observe(player, { attributes: true, attributeFilter: ['class'] });
        skip();
    }
    function bindPlayer(event) {
        watch(event.target.closest?.('.html5-video-player, #movie_player, ytmusic-player') ||
            document.getElementById('movie_player'));
    }
    for (const event of ['DOMContentLoaded', 'yt-navigate-finish', 'loadstart', 'playing']) {
        document.addEventListener(event, bindPlayer, true);
    }
    watch(document.getElementById('movie_player'));
})();
