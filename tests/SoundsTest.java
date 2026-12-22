package io.freemytv;

import java.io.File;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** [custom] Every sound in Settings has its three files, in the APK too, and sounds that were off stay off (tools/test-sounds.sh). */
public final class SoundsTest {
    public static void main(String[] args) throws Exception {
        Set<String> files = new HashSet<>();
        try (ZipFile apk = new ZipFile(args[0])) {
            for (String sound : Sounds.NAMES) {
                for (int kind : new int[] {Sounds.MOVE, Sounds.OK, Sounds.BACK}) {
                    String name = Sounds.file(sound, kind);
                    check(new File("app/assets", name).isFile(), name + " is missing");
                    files.add(new File(name).getName());
                    ZipEntry e = apk.getEntry("assets/" + name);
                    check(e != null && e.getMethod() == ZipEntry.STORED, name + " must be in the APK, not compressed (openFd)");
                    byte[] head = new byte[4];
                    try (InputStream in = apk.getInputStream(e)) {
                        check(in.read(head) == 4 && new String(head, "US-ASCII").equals("fLaC"), name + " isn't a FLAC file");
                    }
                }
            }
        }
        check(files.size() == 30 && files.equals(new HashSet<>(Arrays.asList(new File("app/assets/remote-sounds").list()))), "a file no sound uses");

        check(Sounds.choice(false, null).equals(Sounds.OFF) && Sounds.choice(false, "harp").equals(Sounds.OFF), "sounds that were off stay off");
        check(Sounds.choice(true, null).equals("tock") && Sounds.choice(true, "banana").equals("tock"), "the tock is the default");
        for (String sound : Sounds.NAMES) check(Sounds.choice(true, sound).equals(sound), sound + " is kept");

        for (int level = 0; level < Sounds.LEVELS; level++) {
            check(Sounds.volume(level, Sounds.MOVE, true) * 2 == Sounds.volume(level, Sounds.MOVE, false), "a held arrow is at half");
            check(Sounds.volume(level, Sounds.OK, false) <= 1, "SoundPool's volume ends at 1");
        }
        check(Sounds.volume(Sounds.MEDIUM, Sounds.MOVE, false) == 0.14f, "Medium is the old tock's volume");
        System.out.println("SoundsTest: OK");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
