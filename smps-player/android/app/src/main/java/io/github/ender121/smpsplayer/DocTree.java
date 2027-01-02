package io.github.ender121.smpsplayer;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.regex.Pattern;

/** Copia una carpeta elegida con el selector del sistema (SAF) a almacenamiento propio y devuelve los cambios. */
final class DocTree {
    interface Progress { void msg(String s); boolean cancelled(); }

    // Carpetas que no hacen falta en el teléfono (binarios de otras plataformas, historial de git).
    private static final Pattern SKIP = Pattern.compile("(?i)\\.git|(Windows|Mac|BSD|Linux|Android)-[a-z0-9_]+");

    private static final String[] COLS = {
        DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED };

    private final ContentResolver cr;
    private final Uri tree;
    private int copied, skipped;

    DocTree(ContentResolver cr, Uri tree) { this.cr = cr; this.tree = tree; }

    String rootId() { return DocumentsContract.getTreeDocumentId(tree); }

    /** Copia tree -> dest (solo lo nuevo o cambiado). */
    void pull(File dest, Progress p) throws IOException {
        copied = skipped = 0;
        pullDir(rootId(), dest, p, 0);
        p.msg("Copiados " + copied + " archivos, " + skipped + " ya estaban al día.");
    }

    private void pullDir(String docId, File dir, Progress p, int depth) throws IOException {
        dir.mkdirs();
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        Cursor c = cr.query(kids, COLS, null, null, null);
        if (c == null) throw new IOException("No se puede leer la carpeta");
        java.util.ArrayList<String[]> items = new java.util.ArrayList<String[]>();
        try {
            while (c.moveToNext()) {
                items.add(new String[] { c.getString(0), c.getString(1), c.getString(2),
                    String.valueOf(c.getLong(3)), String.valueOf(c.getLong(4)) });
            }
        } finally { c.close(); }
        for (String[] it : items) {
            if (p.cancelled()) throw new IOException("Cancelado");
            String name = it[1];
            if (name == null || name.contains("/")) continue;
            boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(it[2]);
            if (isDir) {
                if (SKIP.matcher(name).matches()) continue;
                pullDir(it[0], new File(dir, name), p, depth + 1);
                continue;
            }
            File f = new File(dir, name);
            long size = Long.parseLong(it[3]), mod = Long.parseLong(it[4]);
            if (f.isFile() && f.length() == size && (mod == 0 || f.lastModified() >= mod)) { skipped++; continue; }
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, it[0]);
            InputStream in = cr.openInputStream(doc);
            if (in == null) throw new IOException("No se puede leer " + name);
            OutputStream out = new FileOutputStream(f);
            try {
                byte[] b = new byte[1 << 16]; int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            } finally { in.close(); out.close(); }
            if (mod > 0) f.setLastModified(mod);
            copied++;
            if (copied % 200 == 0) p.msg("Copiando... " + copied + " archivos");
        }
    }

    /** Devuelve a la carpeta original los archivos creados o modificados desde `since` (ms). */
    int push(File src, long since, Progress p) throws IOException {
        return pushDir(src, rootId(), since, p);
    }

    private int pushDir(File dir, String docId, long since, Progress p) throws IOException {
        File[] list = dir.listFiles();
        if (list == null) return 0;
        int n = 0;
        for (File f : list) {
            if (f.isDirectory()) {
                if (SKIP.matcher(f.getName()).matches() || !hasNew(f, since)) continue;
                String sub = child(docId, f.getName(), true);
                if (sub != null) n += pushDir(f, sub, since, p);
            } else if (f.lastModified() >= since && !f.getName().endsWith(".p")) {
                String id = child(docId, f.getName(), false);
                Uri doc;
                if (id == null) {
                    Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, docId);
                    doc = DocumentsContract.createDocument(cr, parent, "application/octet-stream", f.getName());
                } else doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                if (doc == null) { p.msg("No se pudo crear " + f.getName()); continue; }
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                OutputStream out = cr.openOutputStream(doc, "wt");
                if (out == null) { in.close(); continue; }
                try {
                    byte[] b = new byte[1 << 16]; int r;
                    while ((r = in.read(b)) > 0) out.write(b, 0, r);
                } finally { in.close(); out.close(); }
                n++;
                p.msg("Guardado " + f.getName());
            }
        }
        return n;
    }

    private static boolean hasNew(File d, long since) {
        File[] l = d.listFiles();
        if (l == null) return false;
        for (File f : l) if (f.isDirectory() ? hasNew(f, since) : f.lastModified() >= since) return true;
        return false;
    }

    /** Busca (o crea si es carpeta) un hijo por nombre; null si es archivo y no existe. */
    private String child(String parentId, String name, boolean createDir) throws IOException {
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId);
        Cursor c = cr.query(kids, COLS, null, null, null);
        if (c != null) {
            try {
                while (c.moveToNext()) if (name.equals(c.getString(1))) return c.getString(0);
            } finally { c.close(); }
        }
        if (!createDir) return null;
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, parentId);
        Uri d = DocumentsContract.createDocument(cr, parent, DocumentsContract.Document.MIME_TYPE_DIR, name);
        return d == null ? null : DocumentsContract.getDocumentId(d);
    }
}
