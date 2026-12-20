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
        currentHost === 'www.youtube.com' ||
        currentHost === 'm.youtube.com' ||
        currentHost === 'music.youtube.com' ||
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
        '.ytp-ad-overlay-container',
        '.ytp-ad-overlay-slot',
        '.ytp-ad-module',
        '.ytp-ad-player-overlay',
        '.ytp-ad-player-overlay-layout',
        '.ytp-ad-progress',
        '.ytp-ad-progress-list',
        'ytd-enforcement-message-view-model',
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
        ? GENERIC_AD_SELECTORS.concat(YOUTUBE_AD_SELECTORS)
        : GENERIC_AD_SELECTORS;

    const COSMETIC_STYLES = ACTIVE_SELECTORS.join(',\n') + ' {\n    display: none !important;\n}\n' +
        (isYouTubeDomain
            ? '\n.ad-showing video, .ad-interrupting video, .html5-video-player.ad-showing video, .html5-video-player.ad-interrupting video, .ytp-ad-player-overlay, .ytp-ad-player-overlay-layout, .ytm-ad-player-overlay-layout {\n    opacity: 0 !important;\n    visibility: hidden !important;\n    pointer-events: none !important;\n}\n'
            : '');

    function injectCosmeticCSS() {
        try {
            if (document.getElementById('peach-shield-css')) return true;
            if (document.head || document.documentElement) {
                const target = document.head || document.documentElement;
                const styleEl = document.createElement('style');
                styleEl.id = 'peach-shield-css';
                styleEl.textContent = COSMETIC_STYLES;
                target.appendChild(styleEl);
                return true;
            }
        } catch (e) { }
        return false;
    }

    if (!injectCosmeticCSS()) {
        document.addEventListener('DOMContentLoaded', injectCosmeticCSS, { once: true });
    }

    // --- Scoped Ad Element Observer ---
    function setupAdObserver() {
        try {
            if (window.__PEACH_SPONSOR_OBSERVER_ACTIVE__) return;
            window.__PEACH_SPONSOR_OBSERVER_ACTIVE__ = true;

            const observerSelectorsList = isYouTubeDomain
                ? [
                    'ins.adsbygoogle',
                    '[data-text-ad]',
                    '[data-ad-id]',
                    '.ad-badge',
                    'ytd-rich-item-renderer:has([aria-label*="Sponsored" i])',
                    'ytm-video-with-context-renderer:has([aria-label*="Sponsored" i])'
                ]
                : [
                    'ins.adsbygoogle',
                    '[data-text-ad]',
                    '[data-ad-id]',
                    'iframe[src*="doubleclick.net"]',
                    'iframe[src*="googlesyndication.com"]',
                    '.promoted-tweet'
                ];
            const SPONSORED_SELECTORS = observerSelectorsList.join(', ');

            function removeSponsoredElements(root) {
                try {
                    if (window.__PEACH_CONFIG__ && window.__PEACH_CONFIG__.shieldActive === false) return;
                    const container = root || document;
                    if (!container.querySelectorAll) return;
                    if (container.nodeType === 1 && container.matches && container.matches(SPONSORED_SELECTORS)) {
                        if (container !== document.body && container !== document.documentElement) {
                            container.style.setProperty('display', 'none', 'important');
                        }
                    }
                    const elements = container.querySelectorAll(SPONSORED_SELECTORS);
                    elements.forEach(el => {
                        try {
                            if (el === document.body || el === document.documentElement) return;
                            el.style.setProperty('display', 'none', 'important');
                        } catch (_) { }
                    });
                } catch (_) { }
            }

            if (document.readyState === 'loading') {
                document.addEventListener('DOMContentLoaded', () => removeSponsoredElements(), { once: true });
            } else {
                removeSponsoredElements();
            }

            let pendingNodes = [];
            let flushScheduled = false;
            function flushPendingNodes() {
                flushScheduled = false;
                const nodes = pendingNodes;
                pendingNodes = [];
                for (let i = 0; i < nodes.length; i++) {
                    if (nodes[i] && nodes[i].isConnected !== false) {
                        removeSponsoredElements(nodes[i]);
                    }
                }
            }

            const observer = new MutationObserver(mutations => {
                for (let i = 0; i < mutations.length; i++) {
                    const added = mutations[i].addedNodes;
                    if (!added) continue;
                    for (let j = 0; j < added.length; j++) {
                        if (added[j] && added[j].nodeType === 1) {
                            pendingNodes.push(added[j]);
                        }
                    }
                }
                if (pendingNodes.length > 0 && !flushScheduled) {
                    flushScheduled = true;
                    setTimeout(flushPendingNodes, 120);
                }
            });

            const target = document.documentElement || document.body;
            if (target) {
                observer.observe(target, { childList: true, subtree: true });
            } else {
                document.addEventListener('DOMContentLoaded', () => {
                    const docTarget = document.documentElement || document.body;
                    if (docTarget) {
                        observer.observe(docTarget, { childList: true, subtree: true });
                    }
                }, { once: true });
            }
        } catch (_) { }
    }

    setupAdObserver();

    // --- YouTube API Payload Interceptor: Strips Ad Breaks at the Network JSON Layer ---
    function setupYouTubePayloadInterceptor() {
        try {
            if (window.__PEACH_YT_INTERCEPTED__) return;
            window.__PEACH_YT_INTERCEPTED__ = true;

            function stripAdsFromPlayerResponse(json) {
                if (!json || typeof json !== 'object') return json;
                // Set to empty arrays so YouTube client code doesn't throw on .length or forEach
                json.adPlacements = [];
                json.adSlots = [];
                json.playerAds = [];
                if (json.adBreakHeartbeatParams) delete json.adBreakHeartbeatParams;
                if (json.adBreakParams) delete json.adBreakParams;
                if (json.adParams) delete json.adParams;
                if (json.adBreakResponse) delete json.adBreakResponse;
                if (json.interstitials) json.interstitials = [];
                if (json.playerConfig) {
                    if (json.playerConfig.adPlacementConfig) delete json.playerConfig.adPlacementConfig;
                    if (json.playerConfig.interstitialConfig) delete json.playerConfig.interstitialConfig;
                }
                if (json.streamingData && json.streamingData.serverAbrStreamingUrl) {
                    delete json.streamingData.serverAbrStreamingUrl;
                }
                if (json.playbackTracking) {
                    if (json.playbackTracking.videostatsPlaybackUrl) delete json.playbackTracking.videostatsPlaybackUrl;
                    if (json.playbackTracking.qoeUrl) delete json.playbackTracking.qoeUrl;
                    if (json.playbackTracking.ptrackingUrl) delete json.playbackTracking.ptrackingUrl;
                    if (json.playbackTracking.atrUrl) delete json.playbackTracking.atrUrl;
                }
                return json;
            }

            function isSponsoredItem(item) {
                if (!item || typeof item !== 'object') return false;
                if (item.adSlotRenderer ||
                    item.promotedSparklesWebRenderer ||
                    item.promotedSparklesTextSearchRenderer ||
                    item.promotedItemRenderer ||
                    item.compactPromotedItemRenderer ||
                    item.compactPromotedVideoRenderer ||
                    item.promotedVideoRenderer ||
                    item.adPlacementRenderer ||
                    item.companionAdRenderer ||
                    item.inFeedAdLayoutRenderer ||
                    item.statementBannerRenderer ||
                    item.bannerPromoRenderer ||
                    item.adRenderer) {
                    return true;
                }
                // Check for sponsored badges inside compactVideoRenderer, videoWithContextRenderer, etc.
                const renderer = item.compactVideoRenderer || item.videoWithContextRenderer || item.videoRenderer;
                if (renderer && Array.isArray(renderer.badges)) {
                    for (const badge of renderer.badges) {
                        const mb = badge && (badge.metadataBadgeRenderer || badge);
                        const label = (mb && (mb.label || mb.text || '')) + '';
                        const style = (mb && mb.style) + '';
                        if (style.includes('SPONSORED') || label.toLowerCase().includes('sponsored') || label.toLowerCase() === 'ad') {
                            return true;
                        }
                    }
                }
                return false;
            }

            function stripAdsFromNextResponse(json) {
                if (!json || typeof json !== 'object') return json;
                try {
                    function cleanArray(arr) {
                        if (!Array.isArray(arr)) return;
                        for (let i = arr.length - 1; i >= 0; i--) {
                            const item = arr[i];
                            if (!item || typeof item !== 'object') continue;
                            if (isSponsoredItem(item)) {
                                arr.splice(i, 1);
                            } else {
                                cleanObject(item);
                            }
                        }
                    }
                    function cleanObject(obj) {
                        if (!obj || typeof obj !== 'object') return;
                        for (const key of Object.keys(obj)) {
                            if (Array.isArray(obj[key])) {
                                cleanArray(obj[key]);
                            } else if (typeof obj[key] === 'object' && obj[key] !== null) {
                                cleanObject(obj[key]);
                            }
                        }
                    }
                    cleanObject(json);
                } catch (e) { }
                return json;
            }

            // Intercept direct page variables if defined at document-start or inline scripts
            try {
                let _ytInitialPlayerResponse = window.ytInitialPlayerResponse;
                Object.defineProperty(window, 'ytInitialPlayerResponse', {
                    get() { return _ytInitialPlayerResponse; },
                    set(val) {
                        _ytInitialPlayerResponse = stripAdsFromPlayerResponse(val);
                    },
                    configurable: true
                });
                if (_ytInitialPlayerResponse) {
                    _ytInitialPlayerResponse = stripAdsFromPlayerResponse(_ytInitialPlayerResponse);
                }
            } catch (e) { }

            try {
                let _ytInitialData = window.ytInitialData;
                Object.defineProperty(window, 'ytInitialData', {
                    get() { return _ytInitialData; },
                    set(val) {
                        _ytInitialData = stripAdsFromNextResponse(val);
                    },
                    configurable: true
                });
                if (_ytInitialData) {
                    _ytInitialData = stripAdsFromNextResponse(_ytInitialData);
                }
            } catch (e) { }

            // Intercept ytcfg player response on mobile
            try {
                if (window.ytcfg && typeof window.ytcfg.set === 'function') {
                    const origYtcfgSet = window.ytcfg.set;
                    window.ytcfg.set = function (key, val) {
                        if (key === 'PLAYER_VARS' && val && typeof val === 'object') {
                            if (val.embedded_player_response) {
                                try {
                                    const parsed = typeof val.embedded_player_response === 'string'
                                        ? JSON.parse(val.embedded_player_response)
                                        : val.embedded_player_response;
                                    stripAdsFromPlayerResponse(parsed);
                                    val.embedded_player_response = JSON.stringify(parsed);
                                } catch (e) { }
                            }
                        }
                        return origYtcfgSet.apply(this, arguments);
                    };
                }
            } catch (e) { }

            const origFetch = window.fetch;
            if (typeof origFetch === 'function') {
                window.fetch = async function (...args) {
                    const rawUrl = typeof args[0] === 'string'
                        ? args[0]
                        : (args[0] && (args[0].url || args[0].href) ? (args[0].url || args[0].href) : '');
                    const response = await origFetch.apply(this, args);
                    if (rawUrl.includes('/youtubei/v1/player')) {
                        try {
                            const clone = response.clone();
                            const json = await clone.json();
                            const cleaned = stripAdsFromPlayerResponse(json);
                            const headers = new Headers(response.headers);
                            headers.delete('content-encoding');
                            headers.delete('content-length');
                            headers.set('content-type', 'application/json; charset=UTF-8');
                            return new Response(JSON.stringify(cleaned), {
                                status: response.status,
                                statusText: response.statusText,
                                headers: headers
                            });
                        } catch (e) {
                            return response;
                        }
                    } else if (rawUrl.includes('/youtubei/v1/next')) {
                        try {
                            const clone = response.clone();
                            const json = await clone.json();
                            const cleaned = stripAdsFromNextResponse(json);
                            const headers = new Headers(response.headers);
                            headers.delete('content-encoding');
                            headers.delete('content-length');
                            headers.set('content-type', 'application/json; charset=UTF-8');
                            return new Response(JSON.stringify(cleaned), {
                                status: response.status,
                                statusText: response.statusText,
                                headers: headers
                            });
                        } catch (e) {
                            return response;
                        }
                    }
                    return response;
                };
            }

            const origXhrOpen = XMLHttpRequest.prototype.open;
            const origXhrSend = XMLHttpRequest.prototype.send;
            const origResponseTextDesc = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'responseText');
            const origResponseDesc = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'response');
            const origResponseTextGetter = origResponseTextDesc ? origResponseTextDesc.get : null;
            const origResponseGetter = origResponseDesc ? origResponseDesc.get : null;

            XMLHttpRequest.prototype.open = function (method, url, ...rest) {
                this.__peach_url = typeof url === 'string' ? url : (url ? url.toString() : '');
                return origXhrOpen.call(this, method, url, ...rest);
            };

            XMLHttpRequest.prototype.send = function (...args) {
                if (this.__peach_url && (this.__peach_url.includes('/youtubei/v1/player') || this.__peach_url.includes('/youtubei/v1/next'))) {
                    const isPlayer = this.__peach_url.includes('/youtubei/v1/player');
                    const self = this;
                    let cleanedText = null;
                    let cleanedObj = null;

                        function tryClean() {
                            if (cleanedText !== null || cleanedObj !== null) return;
                            try {
                                if (self.responseType === 'json') {
                                    const rawObj = origResponseGetter ? origResponseGetter.call(self) : self.response;
                                    if (rawObj && typeof rawObj === 'object') {
                                        cleanedObj = isPlayer ? stripAdsFromPlayerResponse(rawObj) : stripAdsFromNextResponse(rawObj);
                                        try { cleanedText = JSON.stringify(cleanedObj); } catch (_) { }
                                        return;
                                    }
                                } else if (self.responseType === '' || self.responseType === 'text') {
                                    const rawText = origResponseTextGetter ? origResponseTextGetter.call(self) : self.responseText;
                                    if (rawText && typeof rawText === 'string') {
                                        const parsed = JSON.parse(rawText);
                                        cleanedObj = isPlayer ? stripAdsFromPlayerResponse(parsed) : stripAdsFromNextResponse(parsed);
                                        cleanedText = JSON.stringify(cleanedObj);
                                        return;
                                    }
                                }
                            } catch (e) { }
                        }

                        try {
                            Object.defineProperty(this, 'responseText', {
                                get() {
                                    tryClean();
                                    if (cleanedText !== null) return cleanedText;
                                    try {
                                        return origResponseTextGetter ? origResponseTextGetter.call(self) : '';
                                    } catch (_) {
                                        return '';
                                    }
                                },
                                configurable: true
                            });
                            Object.defineProperty(this, 'response', {
                                get() {
                                    tryClean();
                                    if (self.responseType === '' || self.responseType === 'text') {
                                        if (cleanedText !== null) return cleanedText;
                                        try {
                                                return origResponseTextGetter ? origResponseTextGetter.call(self) : '';
                                            } catch (_) {
                                                return '';
                                            }
                                        } else if (self.responseType === 'json') {
                                            if (cleanedObj !== null) return cleanedObj;
                                            try {
                                                return origResponseGetter ? origResponseGetter.call(self) : null;
                                            } catch (_) {
                                                return null;
                                            }
                                        }
                                    if (cleanedText !== null) return cleanedText;
                                    try {
                                        return origResponseGetter ? origResponseGetter.call(self) : null;
                                    } catch (_) {
                                        return null;
                                    }
                                },
                                configurable: true
                            });
                        } catch (e) { }
                    }
                return origXhrSend.apply(this, args);
            };
        } catch (e) { }
    }

    function setupYouTubeAdWatchdog() {
        const SKIP_BUTTON_SELECTORS = [
            '.ytp-ad-skip-button',
            '.ytp-ad-skip-button-modern',
            '.ytp-skip-ad-button',
            '.videoAdUiSkipButton',
            '.ytp-ad-skip-button-slot button',
            '.ytp-ad-overlay-close-button',
            '.ytm-ad-skip-button',
            '.ytp-ad-skip-button-container button'
        ].join(', ');

        function fastSkipAd() {
            try {
                if (window.__PEACH_CONFIG__ && window.__PEACH_CONFIG__.shieldActive === false) return;

                const skipButtons = document.querySelectorAll(SKIP_BUTTON_SELECTORS);
                skipButtons.forEach(btn => {
                    try { btn.click(); } catch (e) { }
                });

                const player = document.getElementById('movie_player') ||
                    document.querySelector('.html5-video-player') ||
                    document.querySelector('ytmusic-player') ||
                    document.querySelector('.player-container');

                // Only trust YouTube's active ad playback classes; static hidden overlay nodes stay in the DOM.
                const isAdActive = (player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'))) ||
                    document.querySelector('.ad-showing, .ad-interrupting') !== null;

                const videos = document.querySelectorAll('video');
                if (isAdActive) {
                    if (player && typeof player.skipAd === 'function') {
                        try { player.skipAd(); } catch (e) { }
                    }
                    videos.forEach(video => {
                        try {
                            // Instant visual blanking — never display ad video frames or fast-forward flashes
                            video.__peach_hid_for_ad = true;
                            video.style.setProperty('opacity', '0', 'important');
                            video.style.setProperty('visibility', 'hidden', 'important');

                            // Zero-noise instant muting
                            if (!video.__peach_muted_for_ad) {
                                video.__peach_muted_for_ad = true;
                                video.__peach_orig_volume = video.volume;
                            }
                            video.muted = true;
                            video.volume = 0;

                            // Immediate programmatic skip — NEVER accelerate playback speed to 16.0
                            if (isFinite(video.duration) && video.duration > 0 && video.duration <= 120) {
                                video.currentTime = video.duration + 0.1;
                            } else if (!isFinite(video.duration) || video.duration === 0) {
                                video.currentTime = 99999;
                            }
                        } catch (e) { }
                    });
                } else {
                    videos.forEach(video => {
                        try {
                            // Cleanly restore video visibility and audio once ad is finished
                            if (video.__peach_hid_for_ad) {
                                video.__peach_hid_for_ad = false;
                                video.style.removeProperty('opacity');
                                video.style.removeProperty('visibility');
                            }

                            if (video.__peach_muted_for_ad) {
                                video.__peach_muted_for_ad = false;
                                video.muted = false;
                                if (typeof video.__peach_orig_volume === 'number' && video.__peach_orig_volume > 0) {
                                    video.volume = video.__peach_orig_volume;
                                } else {
                                    video.volume = 1.0;
                                }
                            }
                            if (video.playbackRate > 2.0) {
                                video.playbackRate = 1.0;
                            }
                        } catch (e) { }
                    });
                }
            } catch (e) { }
        }

        // Attach to video playback events for instant zero-delay trigger
        window.addEventListener('timeupdate', fastSkipAd, true);
        window.addEventListener('playing', fastSkipAd, true);

        // High-frequency polling watchdog
        window.setInterval(fastSkipAd, 150);
    }

    if (isYouTubeDomain) {
        setupYouTubePayloadInterceptor();
        setupYouTubeAdWatchdog();
    }
})();
