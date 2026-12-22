package io.freemytv;

/** [custom] The QR pages' pure part on a computer: Guest Wi-Fi's code (PhotoPage only has to compile). */
public class PhotoPageTest {
    private static int failed;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        check(GuestWifiActivity.qrText("Home;Guest", "pa:ss,\\w").equals("WIFI:T:WPA;S:Home\\;Guest;P:pa\\:ss\\,\\\\w;;"),
                "Wi-Fi code: WPA, special characters escaped");
        check(GuestWifiActivity.qrText("Cafe", "").equals("WIFI:T:nopass;S:Cafe;;"), "Wi-Fi code: an open network has no password");
        if (failed > 0) System.exit(1);
    }
}
