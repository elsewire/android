package org.telegram.tgnet.elsewire;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** The account worker owns this private directory. Only a queued upload survives a restart. */
final class MediaFiles {
    private MediaFiles() {}

    private static File directory(int account) {
        return new File(ApplicationLoader.applicationContext.getNoBackupFilesDir(), "elsewire.media." + account);
    }

    static void clean(int account, JSONObject snapshot) {
        File[] staged = directory(account).listFiles();
        if (staged == null || staged.length == 0) return;
        HashSet<String> live = new HashSet<>();
        if (snapshot != null) {
            JSONArray rows = snapshot.optJSONArray("messages");
            if (rows == null) return;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row != null && "pending".equals(row.optString("status"))) {
                    live.add(row.optString("attachment_path"));
                }
            }
        }
        for (File file : staged) {
            // A failed unlink is retried at the next cleanup, including cold start.
            if (!live.contains(file.getAbsolutePath())) file.delete();
        }
    }

    static JSONObject transfer(int account, Session session, long peer, int message, Uri uri,
                               BooleanSupplier active) throws Exception {
        Context context = ApplicationLoader.applicationContext;
        if (uri == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
                || !DocumentsContract.isDocumentUri(context, uri)) {
            throw new IOException("Expected a system document");
        }
        ContentResolver resolver = context.getContentResolver();
        File dir = directory(account);
        if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("Missing media directory");
        try {
            if (message == 0) {
                JSONObject media = stage(resolver, uri, dir, active);
                if (!active.getAsBoolean()) throw new InterruptedIOException();
                JSONObject queued = session.call("queue", "peer", peer, "text", "", "attachment", media);
                if (!active.getAsBoolean()) throw new InterruptedIOException();
                return session.call("retry", "request_id", queued.getString("request_id"));
            }
            // Native verifies the digest before publishing the local file. Never derive a path
            // from remote metadata or give a document provider access to unverified bytes.
            File local = new File(dir, UUID.randomUUID().toString());
            session.call("download", "message_id", message, "path", local.getAbsolutePath());
            if (!active.getAsBoolean()) throw new InterruptedIOException();
            try (InputStream source = new FileInputStream(local);
                 OutputStream target = resolver.openOutputStream(uri, "wt")) {
                if (target == null) throw new IOException("Unavailable document provider");
                DocumentStreams.copy(source, target, DocumentStreams.LIMIT, active);
            }
            return session.current();
        } finally {
            clean(account, session.current());
        }
    }

    private static JSONObject stage(ContentResolver resolver, Uri uri, File dir, BooleanSupplier active)
            throws Exception {
        String[] columns = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        String name;
        long expected = -1;
        try (Cursor cursor = resolver.query(uri, columns, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("Missing document");
            name = DocumentStreams.filename(cursor.getString(cursor.getColumnIndexOrThrow(columns[0])));
            int size = cursor.getColumnIndex(columns[1]);
            if (size >= 0 && !cursor.isNull(size)) expected = cursor.getLong(size);
            if (expected > DocumentStreams.LIMIT) throw new DocumentStreams.TooLarge();
        }
        String mime = DocumentStreams.mimeType(resolver.getType(uri));
        File local = File.createTempFile("upload-", ".tmp", dir);
        try (InputStream source = resolver.openInputStream(uri);
             FileOutputStream target = new FileOutputStream(local)) {
            if (source == null) throw new IOException("Unavailable document provider");
            DocumentStreams.copy(source, target, DocumentStreams.LIMIT, expected, active);
            target.getFD().sync();
        }
        return new JSONObject().put("filename", name).put("mime", mime).put("path", local.getAbsolutePath());
    }
}
