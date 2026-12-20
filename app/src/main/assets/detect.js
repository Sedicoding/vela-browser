(function () {
    'use strict';
    if (window.__velaInstalled) return;
    window.__velaInstalled = true;

    var bridge = (typeof VelaNative !== 'undefined' && VelaNative && typeof VelaNative.postMessage === 'function') ? VelaNative : null;
    if (!bridge) return;

    var ITEMS = {};
    var ORDER = [];
    var MAX_ITEMS = 30;
    var itemTimer = null;
    var stateTimer = null;
    var scanTimer = null;
    var activeVideo = null;
    var defaultSpeed = (typeof window.__VELA_DEFAULT_SPEED__ === 'number' && window.__VELA_DEFAULT_SPEED__ > 0) ? window.__VELA_DEFAULT_SPEED__ : 1;

    function post(payload) {
        try {
            bridge.postMessage(JSON.stringify(payload));
        } catch (e) {
            /* bridge unavailable while the page is being destroyed */
        }
    }

    function absUrl(value) {
        try {
            return new URL(String(value), location.href).href;
        } catch (e) {
            return String(value || '');
        }
    }

    function pageTitle() {
        return document.title || location.hostname || 'Video';
    }

    function kindOf(url, mime) {
        var u = String(url || '');
        var m = String(mime || '').toLowerCase();
        var path = u.toLowerCase().replace(/[?#].*$/, '');
        if (/\.m3u8$/.test(path) || m.indexOf('mpegurl') >= 0) return 'hls';
        if (/\.mpd$/.test(path) || m.indexOf('dash+xml') >= 0) return 'dash';
        if (/\.(mp4|m4v|webm|mkv|mov|ogv|3gp)$/.test(path) || m.indexOf('video/') === 0) return 'direct';
        return null;
    }

    function isSegment(url) {
        return /\.(ts|m4s|aac|mp3|key|vtt)([?#]|$)/i.test(String(url || ''));
    }

    function scheduleItems() {
        if (itemTimer) return;
        itemTimer = setTimeout(function () {
            itemTimer = null;
            sendItems();
        }, 120);
    }

    function sendItems() {
        var list = [];
        for (var i = 0; i < ORDER.length; i++) {
            var item = ITEMS[ORDER[i]];
            if (item) list.push(item);
        }
        post({ type: 'media', items: list, pageTitle: pageTitle(), pageUrl: location.href });
    }

    function addItem(url, opts) {
        opts = opts || {};
        var raw = String(url || '');
        var key;
        var existing;
        var kind;

        if (opts.protectedStream || raw.indexOf('blob:') === 0 || raw === 'protected:stream') {
            key = 'protected:stream';
            if (!ITEMS[key]) {
                if (ORDER.length >= MAX_ITEMS) return null;
                ITEMS[key] = {
                    url: 'protected:stream',
                    kind: 'stream',
                    title: 'Protected video stream',
                    pageTitle: pageTitle(),
                    origin: 'page',
                    downloadable: false,
                    protectedStream: true,
                    width: 0,
                    height: 0,
                    duration: 0
                };
                ORDER.push(key);
                scheduleItems();
            }
            return ITEMS[key];
        }

        if (!/^https?:/i.test(raw)) return null;

        kind = opts.kind || kindOf(raw, opts.mime);
        if (!kind) return null;
        if (kind !== 'hls' && kind !== 'direct' && isSegment(raw)) return null;

        key = raw;
        existing = ITEMS[key];
        if (!existing) {
            if (ORDER.length >= MAX_ITEMS) return null;
            existing = {
                url: raw,
                kind: kind,
                title: opts.title || pageTitle(),
                pageTitle: pageTitle(),
                poster: opts.poster || '',
                width: 0,
                height: 0,
                duration: 0,
                origin: opts.origin || 'network',
                downloadable: kind === 'hls' || kind === 'direct',
                protectedStream: false,
                mime: opts.mime || ''
            };
            ITEMS[key] = existing;
            ORDER.push(key);
        } else if (kindOf(raw, opts.mime)) {
            existing.kind = kindOf(raw, opts.mime);
            existing.downloadable = existing.kind === 'hls' || existing.kind === 'direct';
        }

        if (opts.fromDom) {
            existing.origin = 'page';
            if (opts.width > 0) existing.width = opts.width;
            if (opts.height > 0) existing.height = opts.height;
            if (opts.duration > 0 && isFinite(opts.duration)) existing.duration = opts.duration;
            if (opts.poster) existing.poster = opts.poster;
            if (opts.mime) existing.mime = opts.mime;
            existing.title = pageTitle();
        } else if (!existing.pageTitle) {
            existing.pageTitle = pageTitle();
        }

        scheduleItems();
        return existing;
    }

    function scanDom() {
        var videos;
        try {
            videos = document.querySelectorAll('video');
        } catch (e) {
            return;
        }
        for (var i = 0; i < videos.length; i++) {
            var v = videos[i];
            var src = v.currentSrc || v.src || '';
            var meta = {
                fromDom: true,
                origin: 'page',
                title: pageTitle(),
                width: v.videoWidth || 0,
                height: v.videoHeight || 0,
                duration: (isFinite(v.duration) ? v.duration : 0),
                poster: v.poster || ''
            };
            if (v.srcObject) {
                addItem('protected:stream', { protectedStream: true, origin: 'page' });
            }
            if (src) {
                if (src.indexOf('blob:') === 0) {
                    addItem('protected:stream', { protectedStream: true, origin: 'page' });
                } else if (/^https?:/i.test(src)) {
                    addItem(src, Object.assign({}, meta, { kind: kindOf(src) || 'direct' }));
                }
            }
            try {
                var sources = v.querySelectorAll('source');
                for (var j = 0; j < sources.length; j++) {
                    var su = sources[j].src || '';
                    var k = kindOf(su, sources[j].type);
                    if (k && /^https?:/i.test(su)) {
                        addItem(absUrl(su), { kind: k, origin: 'network', title: pageTitle(), mime: sources[j].type || '' });
                    }
                }
            } catch (e2) {
                /* ignore */
            }
        }
        scheduleState();
    }

    function scheduleScan() {
        if (scanTimer) return;
        scanTimer = setTimeout(function () {
            scanTimer = null;
            scanDom();
        }, 600);
    }

    function pickVideo() {
        var vids;
        try {
            vids = document.querySelectorAll('video');
        } catch (e) {
            return null;
        }
        var best = null;
        var largest = null;
        var largestArea = -1;
        for (var i = 0; i < vids.length; i++) {
            var v = vids[i];
            if (activeVideo === v && !v.paused && !v.ended) return v;
            if (!v.paused && !v.ended && v.readyState >= 2) {
                if (!best) best = v;
            }
            var area = (v.videoWidth || v.clientWidth || 0) * (v.videoHeight || v.clientHeight || 0);
            if (area > largestArea) {
                largestArea = area;
                largest = v;
            }
        }
        if (best) return best;
        if (activeVideo && document.documentElement.contains(activeVideo)) return activeVideo;
        return largest;
    }

    function currentState() {
        var v = pickVideo();
        if (v) activeVideo = v;
        var playing = !!(v && !v.paused && !v.ended && v.readyState >= 2);
        var fsElement = document.fullscreenElement || document.webkitFullscreenElement || null;
        return {
            type: 'state',
            playing: playing,
            width: v ? (v.videoWidth || 0) : 0,
            height: v ? (v.videoHeight || 0) : 0,
            duration: (v && isFinite(v.duration)) ? v.duration : 0,
            currentTime: v ? (v.currentTime || 0) : 0,
            speed: v ? (v.playbackRate || defaultSpeed) : defaultSpeed,
            fullscreen: !!fsElement,
            hasVideo: !!(v)
        };
    }

    function sendStateNow() {
        if (stateTimer) {
            clearTimeout(stateTimer);
            stateTimer = null;
        }
        post(currentState());
    }

    function scheduleState() {
        if (stateTimer) return;
        stateTimer = setTimeout(function () {
            stateTimer = null;
            post(currentState());
        }, 90);
    }

    function applySpeed(rate) {
        var value = Number(rate);
        if (!(value > 0)) return;
        defaultSpeed = Math.min(4, Math.max(0.25, value));
        try {
            var vids = document.querySelectorAll('video');
            for (var i = 0; i < vids.length; i++) {
                try {
                    vids[i].defaultPlaybackRate = defaultSpeed;
                    vids[i].playbackRate = defaultSpeed;
                } catch (e) {
                    /* some players lock playbackRate until metadata is ready */
                }
            }
        } catch (e2) {
            /* ignore */
        }
    }

    function pauseAll() {
        var count = 0;
        try {
            var vids = document.querySelectorAll('video');
            for (var i = 0; i < vids.length; i++) {
                try {
                    if (!vids[i].paused) {
                        vids[i].pause();
                        count++;
                    }
                } catch (e) {
                    /* ignore */
                }
            }
        } catch (e2) {
            /* ignore */
        }
        return count;
    }

    function requestFullscreen() {
        var v = pickVideo();
        if (!v) return false;
        try {
            if (typeof v.requestFullscreen === 'function') {
                var result = v.requestFullscreen();
                if (result && typeof result.catch === 'function') result.catch(function () {});
                return true;
            }
            if (typeof v.webkitRequestFullscreen === 'function') {
                v.webkitRequestFullscreen();
                return true;
            }
            if (typeof v.webkitEnterFullscreen === 'function') {
                v.webkitEnterFullscreen();
                return true;
            }
        } catch (e) {
            return false;
        }
        return false;
    }

    function exitFullscreen() {
        try {
            if (document.fullscreenElement && document.exitFullscreen) {
                var result = document.exitFullscreen();
                if (result && typeof result.catch === 'function') result.catch(function () {});
            } else if (document.webkitFullscreenElement && document.webkitExitFullscreen) {
                document.webkitExitFullscreen();
            }
        } catch (e) {
            /* ignore */
        }
    }

    function rescan() {
        scanDom();
        sendItems();
        sendStateNow();
        return ORDER.length;
    }

    function getState() {
        return currentState();
    }

    window.__vela = {
        rescan: rescan,
        setSpeed: function (rate) {
            applySpeed(rate);
            scheduleState();
            return defaultSpeed;
        },
        getSpeed: function () { return defaultSpeed; },
        pauseAll: pauseAll,
        requestFullscreen: requestFullscreen,
        exitFullscreen: exitFullscreen,
        getState: getState,
        getMedia: function () {
            var list = [];
            for (var i = 0; i < ORDER.length; i++) if (ITEMS[ORDER[i]]) list.push(ITEMS[ORDER[i]]);
            return list;
        }
    };

    try {
        var mediaEvents = ['loadedmetadata', 'durationchange', 'play', 'playing', 'pause', 'ended', 'resize', 'emptied', 'seeked', 'ratechange'];
        for (var ev = 0; ev < mediaEvents.length; ev++) {
            document.addEventListener(mediaEvents[ev], function (event) {
                var target = event.target;
                if (!target || !target.tagName || target.tagName !== 'VIDEO') return;
                if (event.type === 'play' || event.type === 'playing') activeVideo = target;
                if (event.type === 'loadedmetadata' || event.type === 'play' || event.type === 'playing') {
                    try {
                        if (defaultSpeed !== 1 || Math.abs(target.playbackRate - defaultSpeed) > 0.001) {
                            target.defaultPlaybackRate = defaultSpeed;
                            target.playbackRate = defaultSpeed;
                        }
                    } catch (e3) {
                        /* ignore */
                    }
                }
                scanDom();
                scheduleState();
            }, true);
        }
        document.addEventListener('fullscreenchange', scheduleState, true);
        document.addEventListener('webkitfullscreenchange', scheduleState, true);
    } catch (e4) {
        /* ignore */
    }

    try {
        if (typeof PerformanceObserver === 'function') {
            var observer = new PerformanceObserver(function (list) {
                try {
                    var entries = list.getEntries();
                    for (var i = 0; i < entries.length; i++) {
                        var name = entries[i].name || '';
                        var k = kindOf(name);
                        if (k && /^https?:/i.test(name)) {
                            addItem(name, { kind: k, origin: 'network', title: pageTitle() });
                        }
                    }
                } catch (e5) {
                    /* ignore */
                }
            });
            observer.observe({ entryTypes: ['resource'] });
        }
    } catch (e6) {
        /* PerformanceObserver is not available */
    }

    try {
        if (typeof window.fetch === 'function') {
            var originalFetch = window.fetch;
            window.fetch = function (input, init) {
                var promise = originalFetch.apply(this, arguments);
                try {
                    var raw = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
                    if (raw) {
                        var full = absUrl(raw);
                        if (/^https?:/i.test(full)) {
                            promise.then(function (response) {
                                try {
                                    var contentType = (response && response.headers) ? (response.headers.get('content-type') || '') : '';
                                    var k = kindOf(full, contentType);
                                    if (k) addItem(full, { kind: k, origin: 'network', title: pageTitle(), mime: contentType });
                                } catch (e7) {
                                    /* ignore */
                                }
                            }).catch(function () {});
                        }
                    }
                } catch (e8) {
                    /* ignore */
                }
                return promise;
            };
        }
    } catch (e9) {
        /* fetch is not available */
    }

    try {
        if (window.XMLHttpRequest && XMLHttpRequest.prototype) {
            var originalOpen = XMLHttpRequest.prototype.open;
            var originalSend = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function (method, url) {
                try {
                    this.__velaUrl = absUrl(url);
                } catch (e10) {
                    this.__velaUrl = '';
                }
                return originalOpen.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function () {
                try {
                    var xhr = this;
                    if (xhr.__velaUrl && /^https?:/i.test(xhr.__velaUrl)) {
                        xhr.addEventListener('load', function () {
                            try {
                                var contentType = xhr.getResponseHeader('content-type') || '';
                                var k = kindOf(xhr.__velaUrl, contentType);
                                if (k) addItem(xhr.__velaUrl, { kind: k, origin: 'network', title: pageTitle(), mime: contentType });
                            } catch (e11) {
                                /* ignore */
                            }
                        });
                    }
                } catch (e12) {
                    /* ignore */
                }
                return originalSend.apply(this, arguments);
            };
        }
    } catch (e13) {
        /* XMLHttpRequest is not available */
    }

    try {
        if (typeof MutationObserver === 'function' && document.documentElement) {
            var mutationObserver = new MutationObserver(function (mutations) {
                for (var i = 0; i < mutations.length; i++) {
                    var added = mutations[i].addedNodes;
                    for (var j = 0; j < added.length; j++) {
                        var node = added[j];
                        if (node && node.nodeType === 1) {
                            var tag = node.tagName;
                            if (tag === 'VIDEO' || tag === 'SOURCE' || tag === 'IFRAME' || tag === 'DIV' || tag === 'SCRIPT') {
                                scheduleScan();
                                return;
                            }
                            if (node.querySelector && node.querySelector('video,source')) {
                                scheduleScan();
                                return;
                            }
                        }
                    }
                }
            });
            mutationObserver.observe(document.documentElement, { childList: true, subtree: true });
        }
    } catch (e14) {
        /* ignore */
    }

    try {
        if (document.readyState === 'loading') {
            document.addEventListener('DOMContentLoaded', function () {
                scanDom();
                sendItems();
            });
        } else {
            scanDom();
            sendItems();
        }
        window.addEventListener('load', function () {
            scheduleScan();
            setTimeout(sendItems, 300);
            scheduleState();
        });
        window.addEventListener('pagehide', function () {
            pauseAll();
        });
    } catch (e15) {
        /* ignore */
    }
})();
