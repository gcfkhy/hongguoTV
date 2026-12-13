// SPDX-License-Identifier: GPL-3.0-only
// From OOIUa/hongguo-android, OfficialLoginActivity.kt at da69d7babb88584ffd2f80e77494f93bafc6e1d7.
(function () {
    var phone = document.getElementById('duanju-phone-layout');
    if (phone) {
        if (phone.detachSizing) phone.detachSizing();
        phone.remove();
    }
    var meta = document.querySelector('meta[name="viewport"]');
    if (!meta) {
        meta = document.createElement('meta');
        meta.name = 'viewport';
        document.head.appendChild(meta);
    }
    var scale = Math.max(0.1, Math.min(1, screen.width / 1280));
    meta.content = 'width=1280,initial-scale=' + scale + ',minimum-scale=0.1,maximum-scale=5,user-scalable=yes';
    window.dispatchEvent(new Event('resize'));
})();
