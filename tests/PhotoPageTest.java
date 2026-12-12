package io.freemytv;

/** [custom] The QR pages' pure parts on a computer: PhotoPage's uploads and script text, Guest Wi-Fi's code. */
public class PhotoPageTest {
    private static int failed;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        check(".jpg".equals(PhotoPage.ending("image/jpeg")) && ".png".equals(PhotoPage.ending("IMAGE/PNG; charset=x")),
                "photo types, case and parameters ignored");
        check(PhotoPage.ending("text/html") == null && PhotoPage.ending(null) == null
                && PhotoPage.ending("application/octet-stream") == null, "anything else refused");
        check(PhotoPage.js("They're <b>\\n").equals("They\\'re \\u003cb>\\\\n"), "script text: quote, tag and backslash escaped");
        check(GuestWifiActivity.qrText("Home;Guest", "pa:ss,\\w").equals("WIFI:T:WPA;S:Home\\;Guest;P:pa\\:ss\\,\\\\w;;"),
                "Wi-Fi code: WPA, special characters escaped");
        check(GuestWifiActivity.qrText("Cafe", "").equals("WIFI:T:nopass;S:Cafe;;"), "Wi-Fi code: an open network has no password");
        if (failed > 0) System.exit(1);
    }
}
