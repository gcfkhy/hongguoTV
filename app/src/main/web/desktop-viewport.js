// SPDX-License-Identifier: GPL-3.0-only
// From OOIUa/hongguo-android, OfficialLoginActivity.kt at da69d7babb88584ffd2f80e77494f93bafc6e1d7.
(function () {
    // Scale the complete site as one page, including login and verification dialogs.
    var meta = document.querySelector('meta[name="viewport"]');
    if (!meta) {
        meta = document.createElement('meta');
        meta.name = 'viewport';
        document.head.appendChild(meta);
    }
    if (meta.fitLoginPage) {
        meta.fitLoginPage(true);
        return;
    }
    // Preserve the previous visual masking of SMS digits without changing geometry.
    var privacy = document.createElement('style');
    privacy.textContent = '.web-login-mobile-code__code-input-wrapper input { -webkit-text-security: disc; }';
    document.head.appendChild(privacy);
    var viewport = window.visualViewport;
    var lastWidth = 0, lastHeight = 0, restoreZoom;
    function fit(force) {
        var width = viewport ? Math.round(viewport.width * viewport.scale) : screen.width;
        var height = viewport ? Math.round(viewport.height * viewport.scale) : screen.height;
        if (!width || !height) return;
        if (!force && Math.abs(width - lastWidth) <= 1 && Math.abs(height - lastHeight) <= 1) return;
        lastWidth = width;
        lastHeight = height;
        // Keep the 1280px desktop layout and room for the 488px login dialog on short screens.
        var scale = Math.max(0.1, Math.min(1, width / 1280, height / 520));
        var base = 'width=' + Math.max(1280, Math.ceil(width / scale)) +
            ',initial-scale=' + scale + ',minimum-scale=' + scale + ',maximum-scale=';
        // WebView can zoom into one field and stay there after the keyboard closes.
        // Limit zoom only during the transition, then restore pinch zoom.
        clearTimeout(restoreZoom);
        meta.content = base + scale + ',user-scalable=yes';
        restoreZoom = setTimeout(function () {
            meta.content = base + '5,user-scalable=yes';
        }, 700);
    }
    meta.fitLoginPage = fit;
    function focusChanged(event) {
        if (event.target.tagName === 'INPUT') fit(true);
    }
    document.addEventListener('focusin', focusChanged, true);
    document.addEventListener('focusout', focusChanged, true);
    (viewport || window).addEventListener('resize', function () { fit(false); });
    fit(true);
    window.dispatchEvent(new Event('resize'));
})();
