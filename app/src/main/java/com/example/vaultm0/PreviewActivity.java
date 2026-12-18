package com.example.vaultm0;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.VideoView;

import androidx.core.content.FileProvider;
import androidx.documentfile.provider.DocumentFile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

// M4 不做剪辑、变速、字幕、批注、转码、抢默认打开、联网。
public class PreviewActivity extends Activity {

    private static final int MAX_TEXT_BYTES = 512 * 1024;
    private static final int MAX_IMAGE_SIDE = 1600;

    private enum Kind {
        TEXT, IMAGE, PDF, VIDEO, AUDIO, UNKNOWN
    }

    private String entryId;
    private String relPath;
    private String displayName;
    private String status;
    private String mode;
    private String safUri;

    private TextView titleView;
    private TextView statusView;
    private LinearLayout previewContainer;
    private Button openOtherButton;
    private Button backButton;

    private File currentFile;
    private Uri currentUri;
    private Kind kind = Kind.UNKNOWN;

    private PdfRenderer pdfRenderer;
    private ParcelFileDescriptor pdfFd;
    private ImageView pdfImage;
    private TextView pdfInfo;
    private Button pdfPrev;
    private Button pdfNext;
    private int pdfPageIndex = 0;
    private int pdfPageCount = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_preview);

        titleView = findViewById(R.id.preview_title);
        statusView = findViewById(R.id.preview_status);
        previewContainer = findViewById(R.id.preview_container);
        openOtherButton = findViewById(R.id.button_open_other);
        backButton = findViewById(R.id.button_back);

        Intent i = getIntent();
        entryId = safe(i.getStringExtra("entry_id"));
        relPath = safe(i.getStringExtra("rel_path"));
        displayName = safe(i.getStringExtra("display_name"));
        status = safe(i.getStringExtra("status"));
        mode = safe(i.getStringExtra("mode"));
        safUri = safe(i.getStringExtra("saf_uri"));

        if (TextUtils.isEmpty(displayName)) {
            displayName = relPath;
        }
        titleView.setText("预览：" + displayName);

        backButton.setOnClickListener(v -> finish());

        if ("missing".equals(status)) {
            showMissing();
            return;
        }
        if ("unreadable".equals(status)) {
            showError("文件不可读：权限被拒或无法读取。");
            return;
        }
        if ("NONE".equals(mode)) {
            showError("无权限：请允许所有文件访问，或改用 SAF 目录。");
            return;
        }

        if (!resolveSource()) {
            return;
        }

        byte[] header = readHeader();
        kind = detectKind(header, displayName);

        openOtherButton.setOnClickListener(v -> openWithOtherApp());

        if (kind == Kind.TEXT) {
            showText();
        } else if (kind == Kind.IMAGE) {
            showImage();
        } else if (kind == Kind.PDF) {
            showPdf();
        } else if (kind == Kind.VIDEO || kind == Kind.AUDIO) {
            showVideo();
        } else {
            statusView.setText(
                    "无法识别预览类型，可用其它应用打开。"
            );
        }
    }

    private String safe(String s) {
        return s == null ? "" : s;
    }

    private boolean resolveSource() {
        if ("PUBLIC".equals(mode)) {
            File documents = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOCUMENTS
            );
            File vault = new File(documents, "Vault");
            currentFile = new File(vault, relPath);
            if (!currentFile.exists()) {
                showError("文件已不在：" + currentFile.getAbsolutePath());
                return false;
            }
            if (!currentFile.canRead()) {
                showError("文件不可读：权限被拒。");
                return false;
            }
            return true;
        }

        if ("SAF".equals(mode)) {
            DocumentFile doc = resolveSafDoc();
            if (doc == null || !doc.exists()) {
                showError("SAF 文件不存在或授权失效：" + relPath);
                return false;
            }
            currentUri = doc.getUri();
            return true;
        }

        showError("未知存储模式。");
        return false;
    }

    private DocumentFile resolveSafDoc() {
        if (TextUtils.isEmpty(safUri)) return null;
        try {
            DocumentFile tree = DocumentFile.fromTreeUri(
                    this,
                    Uri.parse(safUri)
            );
            if (tree == null) return null;
            String[] parts = relPath.split("/");
            DocumentFile cur = tree;
            for (String part : parts) {
                if (TextUtils.isEmpty(part)) continue;
                cur = cur.findFile(part);
                if (cur == null) return null;
            }
            return cur;
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] readHeader() {
        InputStream in = null;
        try {
            if (currentFile != null) {
                in = new FileInputStream(currentFile);
            } else if (currentUri != null) {
                in = getContentResolver()
                        .openInputStream(currentUri);
            }
            if (in == null) return new byte[0];
            byte[] buf = new byte[512];
            int read = in.read(buf);
            if (read <= 0) return new byte[0];
            byte[] out = new byte[read];
            System.arraycopy(buf, 0, out, 0, read);
            return out;
        } catch (Exception e) {
            return new byte[0];
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
        }
    }

    private Kind detectKind(byte[] h, String name) {
        String lower = name == null ? "" : name.toLowerCase();

        if (startsWith(h, "%PDF-".getBytes(StandardCharsets.US_ASCII))) {
            return Kind.PDF;
        }
        if (h.length >= 3
                && (h[0] & 0xFF) == 0xFF
                && (h[1] & 0xFF) == 0xD8
                && (h[2] & 0xFF) == 0xFF) {
            return Kind.IMAGE;
        }
        if (h.length >= 8
                && (h[0] & 0xFF) == 0x89
                && h[1] == 'P'
                && h[2] == 'N'
                && h[3] == 'G') {
            return Kind.IMAGE;
        }
        if (h.length >= 4
                && h[0] == 'G'
                && h[1] == 'I'
                && h[2] == 'F'
                && h[3] == '8') {
            return Kind.IMAGE;
        }
        if (h.length >= 12
                && h[0] == 'R'
                && h[1] == 'I'
                && h[2] == 'F'
                && h[3] == 'F'
                && h[8] == 'W'
                && h[9] == 'E'
                && h[10] == 'B'
                && h[11] == 'P') {
            return Kind.IMAGE;
        }
        if (h.length >= 12
                && h[4] == 'f'
                && h[5] == 't'
                && h[6] == 'y'
                && h[7] == 'p') {
            if (lower.endsWith(".m4a")) return Kind.AUDIO;
            return Kind.VIDEO;
        }
        if (h.length >= 3
                && h[0] == 'I'
                && h[1] == 'D'
                && h[2] == '3') {
            return Kind.AUDIO;
        }
        if (h.length >= 2
                && (h[0] & 0xFF) == 0xFF
                && ((h[1] & 0xFF) == 0xFB
                || (h[1] & 0xFF) == 0xF3
                || (h[1] & 0xFF) == 0xF2)) {
            return Kind.AUDIO;
        }
        if (lower.endsWith(".txt") || lower.endsWith(".md")) {
            return Kind.TEXT;
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".png") || lower.endsWith(".webp")
                || lower.endsWith(".gif")) {
            return Kind.IMAGE;
        }
        if (lower.endsWith(".pdf")) return Kind.PDF;
        if (lower.endsWith(".mp3") || lower.endsWith(".m4a")) {
            return Kind.AUDIO;
        }
        if (lower.endsWith(".mp4")) return Kind.VIDEO;
        if (looksLikeText(h)) return Kind.TEXT;
        return Kind.UNKNOWN;
    }

    private boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) return false;
        }
        return true;
    }

    private boolean looksLikeText(byte[] h) {
        if (h.length == 0) return false;
        int printable = 0;
        for (byte b : h) {
            int v = b & 0xFF;
            if (v == 0) return false;
            if (v >= 32 && v < 127) printable++;
            else if (v == 9 || v == 10 || v == 13) printable++;
        }
        return printable * 10 >= h.length * 8;
    }

    private void showText() {
        String text = readAllText();
        TextView tv = new TextView(this);
        tv.setTextSize(15);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        tv.setGravity(Gravity.TOP | Gravity.START);
        tv.setText(text);

        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        previewContainer.addView(
                sv,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );
        statusView.setText("纯文本显示（M4 不做 Markdown 渲染预览）");
    }

    private String readAllText() {
        InputStream in = null;
        try {
            if (currentFile != null) {
                in = new FileInputStream(currentFile);
            } else if (currentUri != null) {
                in = getContentResolver()
                        .openInputStream(currentUri);
            }
            if (in == null) return "";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
                total += len;
                if (total >= MAX_TEXT_BYTES) break;
            }
            String s = new String(
                    out.toByteArray(),
                    StandardCharsets.UTF_8
            );
            if (total >= MAX_TEXT_BYTES) {
                s += "\n\n（内容过长，预览已截断）";
            }
            return s;
        } catch (Exception e) {
            statusView.setText("读取文本失败：" + e.getMessage());
            return "";
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void showImage() {
        Bitmap bmp = decodeBitmap();
        if (bmp == null) {
            showError("图片解码失败：文件损坏或格式不支持。");
            return;
        }
        ImageView iv = new ImageView(this);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setImageBitmap(bmp);

        ScrollView sv = new ScrollView(this);
        sv.addView(iv);
        previewContainer.addView(
                sv,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );
        statusView.setText("图片预览");
    }

    private Bitmap decodeBitmap() {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            if (currentFile != null) {
                BitmapFactory.decodeFile(
                        currentFile.getAbsolutePath(),
                        bounds
                );
            } else {
                InputStream in = getContentResolver()
                        .openInputStream(currentUri);
                if (in != null) {
                    BitmapFactory.decodeStream(in, null, bounds);
                    in.close();
                }
            }
            int sample = 1;
            int w = bounds.outWidth;
            int h = bounds.outHeight;
            while (w / sample > MAX_IMAGE_SIDE
                    || h / sample > MAX_IMAGE_SIDE) {
                sample *= 2;
            }

            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            if (currentFile != null) {
                return BitmapFactory.decodeFile(
                        currentFile.getAbsolutePath(),
                        opt
                );
            }
            InputStream in = getContentResolver()
                    .openInputStream(currentUri);
            if (in == null) return null;
            try {
                return BitmapFactory.decodeStream(in, null, opt);
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    private void showPdf() {
        try {
            if (currentFile != null) {
                pdfFd = ParcelFileDescriptor.open(
                        currentFile,
                        ParcelFileDescriptor.MODE_READ_ONLY
                );
            } else {
                pdfFd = getContentResolver()
                        .openFileDescriptor(currentUri, "r");
            }
            if (pdfFd == null) {
                showError("PDF 打开失败：无法取得文件描述符。");
                return;
            }
            pdfRenderer = new PdfRenderer(pdfFd);
            pdfPageCount = pdfRenderer.getPageCount();
            if (pdfPageCount <= 0) {
                showError("PDF 打开失败：没有页面。");
                return;
            }

            LinearLayout wrap = new LinearLayout(this);
            wrap.setOrientation(LinearLayout.VERTICAL);

            ScrollView sv = new ScrollView(this);
            pdfImage = new ImageView(this);
            pdfImage.setAdjustViewBounds(true);
            pdfImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
            sv.addView(pdfImage);
            LinearLayout.LayoutParams svLp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            0,
                            1
                    );
            wrap.addView(sv, svLp);

            LinearLayout nav = new LinearLayout(this);
            nav.setOrientation(LinearLayout.HORIZONTAL);
            pdfPrev = new Button(this);
            pdfPrev.setText("上一页");
            pdfNext = new Button(this);
            pdfNext.setText("下一页");
            pdfInfo = new TextView(this);
            pdfInfo.setPadding(12, 0, 12, 0);
            nav.addView(pdfPrev);
            nav.addView(pdfInfo);
            nav.addView(pdfNext);
            wrap.addView(nav);

            previewContainer.addView(
                    wrap,
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                    )
            );

            pdfPrev.setOnClickListener(v -> {
                if (pdfPageIndex > 0) {
                    showPdfPage(pdfPageIndex - 1);
                }
            });
            pdfNext.setOnClickListener(v -> {
                if (pdfPageIndex < pdfPageCount - 1) {
                    showPdfPage(pdfPageIndex + 1);
                }
            });

            showPdfPage(0);
            statusView.setText("PDF 内置逐页渲染");
        } catch (Exception e) {
            showError("PDF 打开失败：" + e.getMessage());
        }
    }

    private void showPdfPage(int index) {
        if (pdfRenderer == null) return;
        if (index < 0 || index >= pdfPageCount) return;
        PdfRenderer.Page page = null;
        try {
            page = pdfRenderer.openPage(index);
            int targetW = 1200;
            int targetH = Math.max(
                    1,
                    (int) (page.getHeight()
                            * (targetW / (float) page.getWidth()))
            );
            Bitmap bmp = Bitmap.createBitmap(
                    targetW,
                    targetH,
                    Bitmap.Config.ARGB_8888
            );
            page.render(
                    bmp,
                    null,
                    null,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
            );
            pdfImage.setImageBitmap(bmp);
            pdfPageIndex = index;
            pdfInfo.setText(
                    (index + 1) + "/" + pdfPageCount
            );
            pdfPrev.setEnabled(index > 0);
            pdfNext.setEnabled(index < pdfPageCount - 1);
        } catch (Exception e) {
            statusView.setText("PDF 渲染失败：" + e.getMessage());
        } finally {
            if (page != null) {
                try {
                    page.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void showVideo() {
        Uri uri;
        try {
            uri = sourceUriForExternal();
        } catch (Exception e) {
            showError("播放失败：无法取得文件 URI。");
            return;
        }
        if (uri == null) {
            showError("播放失败：没有可用 URI。");
            return;
        }

        VideoView vv = new VideoView(this);
        MediaController mc = new MediaController(this);
        vv.setMediaController(mc);
        vv.setVideoURI(uri);
        vv.setOnPreparedListener(mp -> vv.start());
        vv.setOnErrorListener((mp, what, extra) -> {
            statusView.setText(
                    "播放失败：" + what + "/" + extra
            );
            return true;
        });
        previewContainer.addView(
                vv,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                )
        );
        statusView.setText(
                kind == Kind.AUDIO ? "音频播放" : "视频播放"
        );
    }

    private Uri sourceUriForExternal() {
        if ("PUBLIC".equals(mode)) {
            if (currentFile == null) return null;
            String authority = getPackageName() + ".fileprovider";
            return FileProvider.getUriForFile(
                    this,
                    authority,
                    currentFile
            );
        }
        return currentUri;
    }

    private void openWithOtherApp() {
        if ("missing".equals(status)) {
            backToRebuild();
            return;
        }
        try {
            Uri uri = sourceUriForExternal();
            if (uri == null) {
                statusView.setText("失败：没有可用文件 URI。");
                return;
            }
            String mime = guessMime();
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "用其它应用打开"));
        } catch (ActivityNotFoundException e) {
            statusView.setText(
                    "失败：没有应用能打开该类型：" + e.getMessage()
            );
        } catch (Exception e) {
            statusView.setText(
                    "失败：用其它应用打开：" + e.getMessage()
            );
        }
    }

    private String guessMime() {
        String lower = displayName == null
                ? ""
                : displayName.toLowerCase();
        if (kind == Kind.TEXT) {
            return lower.endsWith(".md")
                    ? "text/markdown"
                    : "text/plain";
        }
        if (kind == Kind.PDF) return "application/pdf";
        if (kind == Kind.IMAGE) {
            if (lower.endsWith(".png")) return "image/png";
            if (lower.endsWith(".webp")) return "image/webp";
            if (lower.endsWith(".gif")) return "image/gif";
            return "image/jpeg";
        }
        if (kind == Kind.VIDEO) return "video/mp4";
        if (kind == Kind.AUDIO) {
            return lower.endsWith(".m4a")
                    ? "audio/mp4"
                    : "audio/mpeg";
        }
        if (lower.endsWith(".txt")) return "text/plain";
        if (lower.endsWith(".md")) return "text/markdown";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".mp4")) return "video/mp4";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        return "application/octet-stream";
    }

    private void showMissing() {
        statusView.setText("文件已不在：请回主界面重建索引。");
        previewContainer.removeAllViews();
        TextView tv = new TextView(this);
        tv.setText("文件已不在。");
        previewContainer.addView(tv);
        openOtherButton.setText("返回主界面重建索引");
        openOtherButton.setOnClickListener(v -> backToRebuild());
    }

    private void backToRebuild() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
        );
        startActivity(i);
        finish();
    }

    private void showError(String reason) {
        statusView.setText(reason);
        previewContainer.removeAllViews();
        TextView tv = new TextView(this);
        tv.setText(reason);
        previewContainer.addView(tv);
        openOtherButton.setText("返回");
        openOtherButton.setOnClickListener(v -> finish());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            if (pdfRenderer != null) {
                pdfRenderer.close();
            }
        } catch (Exception ignored) {
        }
        try {
            if (pdfFd != null) {
                pdfFd.close();
            }
        } catch (Exception ignored) {
        }
    }
}
// CHECKSUM: 520-16880
