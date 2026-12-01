package th.civic.canlogger;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class FileUtil {

    /** Zips a session folder plus the latest device report into one file next to it. */
    public static File zipSession(Context c, File sessionDir) throws IOException {
        File zip = new File(sessionDir.getParentFile(), sessionDir.getName() + ".zip");
        ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zip));
        try {
            File[] files = sessionDir.listFiles();
            if (files != null) {
                for (File f : files) addFile(zos, f, sessionDir.getName() + "/" + f.getName());
            }
            File report = new File(c.getExternalFilesDir(null), "device_report.txt");
            if (report.exists()) addFile(zos, report, sessionDir.getName() + "/device_report.txt");
        } finally {
            zos.close();
        }
        return zip;
    }

    private static void addFile(ZipOutputStream zos, File f, String name) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        InputStream in = new FileInputStream(f);
        try {
            copy(in, zos);
        } finally {
            in.close();
        }
        zos.closeEntry();
    }

    /** Copies a file into the public Download folder; returns where it went. */
    public static String saveToDownloads(Context c, File src) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, src.getName());
            v.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CanLogger");
            ContentResolver cr = c.getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("สร้างไฟล์ใน Download ไม่ได้");
            OutputStream out = cr.openOutputStream(uri);
            if (out == null) throw new IOException("เปิดไฟล์ใน Download ไม่ได้");
            InputStream in = new FileInputStream(src);
            try {
                copy(in, out);
            } finally {
                in.close();
                out.close();
            }
            return "Download/CanLogger/" + src.getName();
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CanLogger");
            if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("สร้างโฟลเดอร์ไม่ได้");
            File dst = new File(dir, src.getName());
            InputStream in = new FileInputStream(src);
            OutputStream out = new FileOutputStream(dst);
            try {
                copy(in, out);
            } finally {
                in.close();
                out.close();
            }
            return dst.getPath();
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
