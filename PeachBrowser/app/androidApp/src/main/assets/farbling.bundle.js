/**
 * Peach Browser — Anti-Fingerprinting Farbler
 */
(function initPeachFarbler() {
    'use strict';

    if (window.__PEACH_FARBLER_ACTIVE__) return;

    let currentHost = '';
    try {
        currentHost = (location.hostname || '').toLowerCase();
        if (!currentHost && window.top && window.top.location) {
            currentHost = (window.top.location.hostname || '').toLowerCase();
        }
    } catch (e) { }

    if (!currentHost) return;

    // Only dedicated HTTPS identity documents get native graphics/audio APIs.
    // A provider name elsewhere in the URL, or a generic /login, grants nothing.
    const secure = location.protocol === 'https:' && !location.port;
    if (secure && (
        ['accounts.google.com', 'appleid.apple.com', 'login.microsoftonline.com',
            'login.live.com', 'auth.openai.com', 'challenges.cloudflare.com'].includes(currentHost) ||
        (['auth0.com', 'okta.com', 'clerk.com', 'clerk.accounts.dev'].some(d =>
            currentHost === d || currentHost.endsWith('.' + d)) &&
            /\/(?:u|login|oauth2?|authorize|sign-in|sign-up|sso|saml)(?:\/|$)/i.test(location.pathname))
    )) return;

    // Some portals draw their own security code. Check just the canvas being read,
    // including late-rendered SPA forms. Never read inputs or scan the whole document.
    function verificationCanvas(canvas) {
        if (!secure || !canvas || !canvas.isConnected ||
            !/(captcha|security[-_]?code)/i.test(canvas.id || '')) return false;
        const form = canvas.closest('form');
        return !!form && !!form.querySelector(
            'input[type="password"],input[autocomplete="one-time-code"],input[name*="captcha" i]'
        );
    }

    try {
        if (window.PeachNativeBridge && typeof window.PeachNativeBridge.isFarblingActive === 'function') {
            if (!window.PeachNativeBridge.isFarblingActive(currentHost)) {
                return;
            }
        } else if (window.__PEACH_CONFIG__) {
            if (window.__PEACH_CONFIG__.isSiteException === true || window.__PEACH_CONFIG__.farblingActive === false) {
                return;
            }
        }
    } catch (e) { }

    window.__PEACH_FARBLER_ACTIVE__ = true;

    try {
        const sessionEntropy = (typeof window.__PEACH_SESSION_SALT__ === 'number') ? window.__PEACH_SESSION_SALT__ : Math.floor(Math.random() * 1000000);
        let seed = sessionEntropy;
        for (let i = 0; i < currentHost.length; i++) {
            seed = ((seed << 5) - seed) + currentHost.charCodeAt(i);
            seed |= 0;
        }

        const pseudoRandom = () => {
            seed = (Math.abs(seed * 9301 + 49297)) % 233280;
            return seed / 233280;
        };

        let origGetImageData = null;
        if (typeof CanvasRenderingContext2D !== 'undefined' && CanvasRenderingContext2D.prototype.getImageData) {
            origGetImageData = CanvasRenderingContext2D.prototype.getImageData;
            CanvasRenderingContext2D.prototype.getImageData = new Proxy(origGetImageData, {
                apply(target, thisArg, argArray) {
                    const imageData = Reflect.apply(target, thisArg, argArray);
                    try {
                        if (imageData && imageData.data && imageData.data.length > 16 && !verificationCanvas(thisArg.canvas)) {
                                const canvasW = thisArg && thisArg.canvas ? thisArg.canvas.width : (argArray[2] || 0);
                                const canvasH = thisArg && thisArg.canvas ? thisArg.canvas.height : (argArray[3] || 0);
                                if (canvasW > 0 && canvasW <= 1024 && canvasH > 0 && canvasH <= 1024) {
                                    const pixelIndex = Math.floor(pseudoRandom() * (imageData.data.length / 4)) * 4;
                                    if (pixelIndex >= 0 && pixelIndex < imageData.data.length) {
                                        imageData.data[pixelIndex] = imageData.data[pixelIndex] ^ 1;
                                    }
                                }
                            }
                        } catch (e) { }
                        return imageData;
                    }
            });
        }

        if (typeof HTMLCanvasElement !== 'undefined' && HTMLCanvasElement.prototype.toDataURL) {
            const origToDataURL = HTMLCanvasElement.prototype.toDataURL;
            HTMLCanvasElement.prototype.toDataURL = new Proxy(origToDataURL, {
                apply(target, thisArg, argArray) {
                    try {
                        if (thisArg && thisArg.width > 0 && thisArg.width <= 1024 && thisArg.height > 0 && thisArg.height <= 1024 && !verificationCanvas(thisArg)) {
                            // Clone onto a temporary canvas so the visible page canvas is never mutated.
                            const copy = document.createElement('canvas');
                            copy.width = thisArg.width;
                            copy.height = thisArg.height;
                            const copyCtx = copy.getContext && copy.getContext('2d');
                            if (copyCtx) {
                                copyCtx.drawImage(thisArg, 0, 0);
                                const img = origGetImageData ? origGetImageData.call(copyCtx, 0, 0, 1, 1) : copyCtx.getImageData(0, 0, 1, 1);
                                if (img && img.data && img.data.length >= 4) {
                                    img.data[0] = img.data[0] ^ 1;
                                    copyCtx.putImageData(img, 0, 0);
                                }
                                return Reflect.apply(target, copy, argArray);
                            }
                        }
                    } catch (e) { }
                    return Reflect.apply(target, thisArg, argArray);
                }
            });
        }

        if (typeof AudioBuffer !== 'undefined' && AudioBuffer.prototype.getChannelData) {
            const origGetChannelData = AudioBuffer.prototype.getChannelData;
            const farbledChannels = typeof WeakMap !== 'undefined' ? new WeakMap() : null;
            AudioBuffer.prototype.getChannelData = new Proxy(origGetChannelData, {
                apply(target, thisArg, argArray) {
                    const data = Reflect.apply(target, thisArg, argArray);
                    try {
                        const channel = argArray && argArray.length > 0 ? (Number(argArray[0]) || 0) : 0;
                        const canTrack = farbledChannels && thisArg && typeof thisArg === 'object';
                        let seen = canTrack ? farbledChannels.get(thisArg) : null;
                        if (data && data.length > 10 && data.length <= 8192 && (!canTrack || !seen || !seen.has(channel))) {
                            if (canTrack) {
                                if (!seen) {
                                    seen = new Set();
                                    farbledChannels.set(thisArg, seen);
                                }
                                seen.add(channel);
                            }
                            const idx = Math.floor(pseudoRandom() * data.length);
                            if (idx >= 0 && idx < data.length) {
                                data[idx] += (pseudoRandom() - 0.5) * 0.0000001;
                            }
                        }
                    } catch (e) { }
                    return data;
                }
            });
        }
    } catch (e) { }
})();
