// SPDX-License-Identifier: GPL-3.0-only
// Adapted for Duanju Mobile on 2026-12-12. Only the value type is used.
package com.hongguo.api.service;
import com.hongguo.api.playback.AndroidPlaybackProfile;

public final class PlaybackDevice {
    private PlaybackDevice() {}
    public static final class Identity {
        public final String deviceId;
        public final String iid;
        public final String cdid;
        /** 注册响应下发的匿名 Cookie；可能为空。 */
        public final String cookie;
        /** 注册下发的不透明设备标识（klink_egdi），官方播放 query 会带；可能为空。 */
        public final String egdi;
        public final AndroidPlaybackProfile.Hardware hardware;

        public Identity(String deviceId, String iid, String cdid, String cookie) {
            this(deviceId, iid, cdid, cookie, "");
        }

        public Identity(String deviceId, String iid, String cdid, String cookie, String egdi) {
            this(deviceId, iid, cdid, cookie, egdi, AndroidPlaybackProfile.DEFAULT_HARDWARE);
        }

        public Identity(String deviceId, String iid, String cdid, String cookie, String egdi,
                AndroidPlaybackProfile.Hardware hardware) {
            this.deviceId = deviceId;
            this.iid = iid;
            this.cdid = cdid;
            this.cookie = cookie;
            this.egdi = egdi == null ? "" : egdi;
            this.hardware = hardware == null ? AndroidPlaybackProfile.DEFAULT_HARDWARE : hardware;
        }

        /** A renewal can update credentials without changing the device bound to a recommendation cursor. */
        public boolean sameDevice(Identity other) {
            return other != null && deviceId.equals(other.deviceId) && iid.equals(other.iid)
                    && cdid.equals(other.cdid);
        }

        @Override
        public String toString() {
            return "PlaybackDevice.Identity([redacted])";
        }
    }
}
