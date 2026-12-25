package com.mhx.panel;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;

import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.FileHeader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;

/**
 * Safe ZIP staging helper. The archive and extracted content stay in this app's
 * private no-backup directory; the source Uri (for example Downloads) is read-only
 * and is never deleted or moved.
 *
 * This deliberately does not write into another app's protected directories.
 */
public final class PrivateZipStager {
    private static final long MAX_ARCHIVE_BYTES = 512L * 1024L * 1024L;
    private static final long MAX_EXPANDED_BYTES = 768L * 1024L * 1024L;
    private static final int MAX_ENTRIES = 2000;

    private PrivateZipStager() {}

    public static final class Result {
        public final File archive;
        public final File extractionDirectory;
        public final File outputFile;
        Result(File a, File d, File o) {
            archive = a; extractionDirectory = d; outputFile = o;
        }
    }

    /**
     * Copies the selected ZIP to app-private storage, validates its entry names,
     * decrypts it with the admin-configured password, and maps one internal file
     * to a requested output name. Does not modify the original Downloads item.
     */
    public static Result stageAndExtract(Context context, Uri source,
                                         char[] password, String expectedInternalName,
                                         String outputName) throws Exception {
        if (context == null || source == null) throw new IllegalArgumentException("ফাইল নির্বাচন করুন");
        if (password == null || password.length == 0) throw new IllegalArgumentException("ZIP password সেট করা নেই");
        String expected = safeRelativeName(expectedInternalName);
        String output = safeLeafName(outputName);

        File base = new File(context.getNoBackupFilesDir(), "mhx_private_stage");
        if (!base.exists() && !base.mkdirs()) throw new Exception("Private temp directory তৈরি করা যায়নি");
        lockDown(base, true);

        String token = "job_" + Long.toHexString(System.nanoTime());
        File job = new File(base, token);
        if (!job.mkdir()) throw new Exception("Private staging folder তৈরি করা যায়নি");
        lockDown(job, true);

        File archive = new File(job, "source.zip");
        File extracted = new File(job, "extracted");
        if (!extracted.mkdir()) throw new Exception("Extraction folder তৈরি করা যায়নি");
        lockDown(extracted, true);

        try {
            copyFromUri(context.getContentResolver(), source, archive);
            if (!archive.isFile() || archive.length() < 22 || archive.length() > MAX_ARCHIVE_BYTES)
                throw new Exception("ZIP ফাইলের আকার গ্রহণযোগ্য নয়");
            lockDown(archive, false);

            ZipFile zip = new ZipFile(archive, password);
            if (!zip.isValidZipFile()) throw new Exception("ZIP ফাইলটি সঠিক নয়");
            List<FileHeader> headers = zip.getFileHeaders();
            if (headers == null || headers.isEmpty() || headers.size() > MAX_ENTRIES)
                throw new Exception("ZIP entry সংখ্যা গ্রহণযোগ্য নয়");
            long expanded = 0L;
            boolean expectedFound = false;
            for (FileHeader h : headers) {
                String entry = safeRelativeName(h.getFileName());
                if (!h.isDirectory()) {
                    long size = Math.max(0L, h.getUncompressedSize());
                    expanded += size;
                    if (expanded > MAX_EXPANDED_BYTES) throw new Exception("ZIP extraction size limit অতিক্রম করেছে");
                    if (entry.equals(expected)) expectedFound = true;
                }
            }
            if (!expectedFound) throw new Exception("ZIP-এর ভিতরে নির্ধারিত file name পাওয়া যায়নি");

            zip.extractAll(extracted.getAbsolutePath());
            File internal = new File(extracted, expected);
            String root = extracted.getCanonicalPath() + File.separator;
            if (!internal.getCanonicalPath().startsWith(root) || !internal.isFile())
                throw new Exception("Extracted file নিরাপদভাবে যাচাই করা যায়নি");

            File mapped = new File(internal.getParentFile(), output);
            if (!internal.equals(mapped) && !internal.renameTo(mapped)) {
                copyFile(internal, mapped);
            }
            lockDown(mapped, false);
            return new Result(archive, extracted, mapped);
        } catch (Exception e) {
            deleteTree(job);
            throw e;
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
    }

    /** Stages an already selected ZIP cached inside this app; original external file is untouched. */
    public static Result stageAndExtractFile(Context context, File sourceArchive,
                                             char[] password, String expectedInternalName,
                                             String outputName) throws Exception {
        if (context == null || sourceArchive == null || !sourceArchive.isFile())
            throw new IllegalArgumentException("ZIP ফাইল নির্বাচন করুন");
        if (password == null || password.length == 0) throw new IllegalArgumentException("ZIP password সেট করা নেই");
        String expected = safeRelativeName(expectedInternalName);
        String output = safeLeafName(outputName);
        File base = new File(context.getNoBackupFilesDir(), "mhx_private_stage");
        if (!base.exists() && !base.mkdirs()) throw new Exception("Private temp directory তৈরি করা যায়নি");
        lockDown(base, true);
        String token = "job_" + Long.toHexString(System.nanoTime());
        File job = new File(base, token);
        if (!job.mkdir()) throw new Exception("Private staging folder তৈরি করা যায়নি");
        lockDown(job, true);
        File archive = new File(job, "source.zip");
        File extracted = new File(job, "extracted");
        if (!extracted.mkdir()) throw new Exception("Extraction folder তৈরি করা যায়নি");
        lockDown(extracted, true);
        try {
            copyFile(sourceArchive, archive);
            if (archive.length() < 22 || archive.length() > MAX_ARCHIVE_BYTES) throw new Exception("ZIP ফাইলের আকার গ্রহণযোগ্য নয়");
            lockDown(archive, false);
            ZipFile zip = new ZipFile(archive, password);
            if (!zip.isValidZipFile()) throw new Exception("ZIP ফাইলটি সঠিক নয়");
            List<FileHeader> headers = zip.getFileHeaders();
            if (headers == null || headers.isEmpty() || headers.size() > MAX_ENTRIES) throw new Exception("ZIP entry সংখ্যা গ্রহণযোগ্য নয়");
            long expanded = 0L; boolean found = false;
            for (FileHeader h : headers) {
                String entry = safeRelativeName(h.getFileName());
                if (!h.isDirectory()) {
                    expanded += Math.max(0L, h.getUncompressedSize());
                    if (expanded > MAX_EXPANDED_BYTES) throw new Exception("ZIP extraction size limit অতিক্রম করেছে");
                    if (entry.equals(expected)) found = true;
                }
            }
            if (!found) throw new Exception("ZIP-এর ভিতরে নির্ধারিত file name পাওয়া যায়নি");
            zip.extractAll(extracted.getAbsolutePath());
            File internal = new File(extracted, expected);
            String root = extracted.getCanonicalPath() + File.separator;
            if (!internal.getCanonicalPath().startsWith(root) || !internal.isFile()) throw new Exception("Extracted file নিরাপদভাবে যাচাই করা যায়নি");
            File mapped = new File(internal.getParentFile(), output);
            if (!internal.equals(mapped) && !internal.renameTo(mapped)) copyFile(internal, mapped);
            lockDown(mapped, false);
            return new Result(archive, extracted, mapped);
        } catch (Exception e) { deleteTree(job); throw e; }
        finally { java.util.Arrays.fill(password, '\0'); }
    }

    private static String safeRelativeName(String name) throws Exception {
        if (name == null) throw new Exception("ZIP entry name নেই");
        String n = name.replace('\\', '/');
        while (n.startsWith("./")) n = n.substring(2);
        while (n.endsWith("/")) n = n.substring(0, n.length() - 1);
        if (n.isEmpty() || n.startsWith("/") || n.matches("^[A-Za-z]:.*"))
            throw new Exception("ZIP-এ অনিরাপদ path পাওয়া গেছে");
        for (String part : n.split("/")) {
            if (part.equals("..") || part.isEmpty()) throw new Exception("ZIP path traversal আটকানো হয়েছে");
        }
        return n;
    }

    private static String safeLeafName(String name) throws Exception {
        if (name == null || name.trim().isEmpty()) throw new Exception("Output file name দিন");
        String n = name.trim();
        if (n.contains("/") || n.contains("\\") || n.equals(".") || n.equals(".."))
            throw new Exception("Output name-এ শুধু file name দিন");
        return n;
    }

    private static void copyFromUri(ContentResolver resolver, Uri uri, File out) throws Exception {
        try (InputStream in = resolver.openInputStream(uri);
             FileOutputStream os = new FileOutputStream(out)) {
            if (in == null) throw new Exception("নির্বাচিত file পড়া যাচ্ছে না");
            byte[] buffer = new byte[32 * 1024];
            long total = 0;
            int n;
            while ((n = in.read(buffer)) != -1) {
                total += n;
                if (total > MAX_ARCHIVE_BYTES) throw new Exception("ZIP ফাইল 512 MB-এর বেশি");
                os.write(buffer, 0, n);
            }
            os.getFD().sync();
        }
    }

    private static void copyFile(File src, File dst) throws Exception {
        try (InputStream in = new java.io.FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] b = new byte[32 * 1024]; int n;
            while ((n = in.read(b)) != -1) out.write(b, 0, n);
            out.getFD().sync();
        }
    }

    private static void lockDown(File f, boolean directory) {
        f.setReadable(false, false);
        f.setWritable(false, false);
        f.setExecutable(false, false);
        if (directory) {
            f.setReadable(true, true); f.setWritable(true, true); f.setExecutable(true, true);
        } else {
            f.setReadable(true, true); f.setWritable(true, true);
        }
    }

    public static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        // Restore owner write bit before deleting read-only files/directories.
        f.setWritable(true, true);
        f.delete();
    }
}
