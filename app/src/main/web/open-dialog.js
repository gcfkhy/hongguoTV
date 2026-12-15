// SPDX-License-Identifier: GPL-3.0-only
// From OOIUa/hongguo-android, OfficialLoginActivity.kt at da69d7babb88584ffd2f80e77494f93bafc6e1d7.
if (!document.querySelector('[class*="pc-login-dialog-"]')) {
    window.dispatchEvent(new CustomEvent('hongguo:pc-open-login', {detail:{}}));
}
