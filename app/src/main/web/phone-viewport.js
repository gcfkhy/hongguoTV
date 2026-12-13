// SPDX-License-Identifier: GPL-3.0-only
// Layout only. The website owns all inputs, consent, challenges and actions.
(function () {
    var meta = document.querySelector('meta[name="viewport"]');
    if (!meta) {
        meta = document.createElement('meta');
        meta.name = 'viewport';
        document.head.appendChild(meta);
    }
    // The site unmounts the desktop dialog at its mobile breakpoint. Keep the
    // desktop document and size only the visible dialog to the available area.
    meta.content = 'width=1280,initial-scale=1,minimum-scale=0.1,maximum-scale=5,user-scalable=yes';
    if (!document.getElementById('duanju-phone-layout')) {
        var style = document.createElement('style');
        style.id = 'duanju-phone-layout';
        style.textContent = `
            [class*="pc-backdrop-"] {
                box-sizing: border-box !important; padding: 0 !important;
                zoom: var(--duanju-fit, 1);
                width: var(--duanju-width) !important; height: var(--duanju-height) !important;
                top: 0 !important; left: 0 !important; right: auto !important; bottom: auto !important;
            }
            [class*="pc-login-dialog-"] {
                width: 100% !important; max-width: 480px !important;
                max-height: 100% !important; height: 100% !important;
                overflow-y: auto !important; overscroll-behavior: contain;
                -webkit-text-size-adjust: 100%; border-radius: 12px !important;
            }
            [class*="pc-login-dialog-"]::after { display: none !important; }
            [class*="pc-login-dialog-"] .web-login-container,
            [class*="pc-login-dialog-"] .web-login,
            [class*="pc-login-dialog-"] .web-login-union__login {
                height: auto !important; flex-direction: column !important;
            }
            [class*="pc-login-dialog-"] [class*="dialog-title-"] {
                left: 5% !important; top: var(--duanju-title-top) !important; font-size: 20px !important;
            }
            [class*="pc-login-dialog-"] .web-login-union__login__form {
                width: 100% !important; flex: none !important; padding: var(--duanju-form-top) 5% 0 !important;
            }
            [class*="pc-login-dialog-"] .web-login-union__login__form__content {
                width: 100% !important;
            }
            [class*="pc-login-dialog-"] .web-login-union__login__scan-code {
                flex: none !important; padding: 36px 5% 28px !important; width: 100% !important;
            }
            [class*="pc-login-dialog-"] .web-login-mobile-code__button-wrapper {
                margin-top: var(--duanju-button-gap) !important; padding: 0 !important;
            }
            [class*="pc-login-dialog-"] [class*="pc-agreement-note-"] {
                left: 5% !important; right: 5% !important; width: auto !important;
                top: calc(var(--duanju-form-top) + 187px) !important; white-space: normal !important;
                align-items: flex-start !important; color: #c8c9c9 !important;
            }
            [class*="pc-login-dialog-"] .web-login-button-input__input,
            [class*="pc-login-dialog-"] .web-login-normal-input__input {
                min-width: 0 !important; height: 22px !important; font-size: 16px !important;
            }
            [class*="pc-login-dialog-"] .web-login-button-input__input-wrapper { min-width: 0 !important; }
            [class*="pc-login-dialog-"] .web-login-button-input__button-text {
                min-height: 40px; white-space: nowrap;
            }
            [class*="pc-login-dialog-"] .web-login-mobile-code__code-input-wrapper input {
                -webkit-text-security: disc;
            }
        `;
        document.head.appendChild(style);
        var viewport = window.visualViewport;
        var lastWidth = 0;
        var fitScale = 1;
        function fit() {
            var width = viewport ? viewport.width : screen.width;
            var height = viewport ? viewport.height : window.innerHeight;
            // WebView can preserve the old CSS width on rotation. Correct the
            // scale only when the physical width changes, leaving pinch zoom alone.
            var available = Math.round(width * (viewport ? viewport.scale : 1));
            if (Math.abs(available - lastWidth) > 2) {
                lastWidth = available;
                fitScale = viewport && viewport.scale > 1.25 ? viewport.scale : 1;
                document.documentElement.style.setProperty('--duanju-fit', String(1 / fitScale));
            }
            document.documentElement.style.setProperty('--duanju-width', Math.round(width * fitScale) + 'px');
            document.documentElement.style.setProperty('--duanju-height', Math.round(height * fitScale) + 'px');
            // Make room for the login button above the keyboard. Keep the
            // website's error line and agreement links between code and button.
            var compact = height * fitScale < 414;
            document.documentElement.style.setProperty('--duanju-title-top', compact ? '6px' : '20px');
            document.documentElement.style.setProperty('--duanju-form-top', compact ? '48px' : '80px');
            document.documentElement.style.setProperty('--duanju-button-gap', compact ? '56px' : '88px');
        }
        if (viewport) viewport.addEventListener('resize', fit);
        window.addEventListener('resize', fit);
        style.detachSizing = function () {
            if (viewport) viewport.removeEventListener('resize', fit);
            window.removeEventListener('resize', fit);
            document.documentElement.style.removeProperty('--duanju-fit');
            document.documentElement.style.removeProperty('--duanju-width');
            document.documentElement.style.removeProperty('--duanju-height');
            document.documentElement.style.removeProperty('--duanju-title-top');
            document.documentElement.style.removeProperty('--duanju-form-top');
            document.documentElement.style.removeProperty('--duanju-button-gap');
        };
        fit();
        window.scrollTo(0, 0);
    }
    window.dispatchEvent(new Event('resize'));
})();
