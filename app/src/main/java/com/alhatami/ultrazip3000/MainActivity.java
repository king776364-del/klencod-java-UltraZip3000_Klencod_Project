package com.alhatami.ultrazip3000;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class MainActivity extends Activity {

    private static final int REQ_PICK_FILE = 3001;
    private static final int DEFAULT_PASSES = 3000;

    private Button btnPickFile;
    private Button btnStartCompress;
    private EditText etPassesCount;
    private EditText etOutputDir;
    private TextView tvSelectedFile;
    private TextView tvSizeStats;
    private TextView tvStatus;
    private TextView tvLog;
    private ProgressBar progressBar;

    private Uri selectedFileUri = null;
    private String selectedFileName = null;
    private long selectedFileSize = 0L;
    private volatile boolean isRunning = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        btnPickFile = findViewById(R.id.btnPickFile);
        btnStartCompress = findViewById(R.id.btnStartCompress);
        etPassesCount = findViewById(R.id.etPassesCount);
        etOutputDir = findViewById(R.id.etOutputDir);
        tvSelectedFile = findViewById(R.id.tvSelectedFile);
        tvSizeStats = findViewById(R.id.tvSizeStats);
        tvStatus = findViewById(R.id.tvStatus);
        tvLog = findViewById(R.id.tvLog);
        progressBar = findViewById(R.id.progressBar);

        File defaultOut = new File(Environment.getExternalStorageDirectory(), "UltraZip3000");
        etOutputDir.setText(defaultOut.getAbsolutePath());
        etPassesCount.setText(String.valueOf(DEFAULT_PASSES));

        requestStoragePermissionsIfNeeded();

        btnPickFile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isRunning) {
                    Toast.makeText(MainActivity.this, "عملية الضغط جارية حالياً...", Toast.LENGTH_SHORT).show();
                    return;
                }
                openFilePicker();
            }
        });

        btnStartCompress.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isRunning) {
                    appendLog("العملية قيد التشغيل بالفعل...");
                    return;
                }
                if (selectedFileUri == null) {
                    Toast.makeText(MainActivity.this, "يرجى اختيار ملف أولاً!", Toast.LENGTH_SHORT).show();
                    return;
                }
                startMultiPassZipCompression();
            }
        });
    }

    private void requestStoragePermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= 23) {
            List<String> needed = new ArrayList<String>();
            if (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(android.Manifest.permission.READ_EXTERNAL_STORAGE);
            }
            if (checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
            }
            if (!needed.isEmpty()) {
                requestPermissions(needed.toArray(new String[0]), 2026);
            }
        }
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception ignored) {
            }
        }
    }

    private void openFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQ_PICK_FILE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FILE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            selectedFileUri = data.getData();
            queryFileMetadata(selectedFileUri);
            tvSelectedFile.setText("الملف المختار: " + selectedFileName + "\nالحجم الأصلي: " + formatBytes(selectedFileSize));
            tvSizeStats.setText("جاهز للضغط المتكرر (3000 ضغطة ZIP) بأقصى مستوى ضغط (Level 9)");
            appendLog("تم اختيار الملف: " + selectedFileName + " (" + formatBytes(selectedFileSize) + ")");
        }
    }

    private void queryFileMetadata(Uri uri) {
        selectedFileName = "file_target.bin";
        selectedFileSize = 0L;
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (nameIdx != -1) {
                    selectedFileName = cursor.getString(nameIdx);
                }
                if (sizeIdx != -1) {
                    selectedFileSize = cursor.getLong(sizeIdx);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    private void startMultiPassZipCompression() {
        final String outDirStr = etOutputDir.getText().toString().trim();
        if (TextUtils.isEmpty(outDirStr)) {
            Toast.makeText(this, "يرجى تحديد مجلد الحفظ", Toast.LENGTH_SHORT).show();
            return;
        }

        int passes = DEFAULT_PASSES;
        try {
            passes = Integer.parseInt(etPassesCount.getText().toString().trim());
            if (passes < 1) passes = 1;
            else if (passes > 10000) passes = 10000;
        } catch (NumberFormatException e) {
            passes = DEFAULT_PASSES;
        }

        final int totalPasses = passes;
        isRunning = true;
        setUiRunning(true);
        tvLog.setText("");
        progressBar.setIndeterminate(false);
        progressBar.setMax(totalPasses);
        progressBar.setProgress(0);

        appendLog("بدء عملية الضغط المتتالي (" + totalPasses + " ضغطة ZIP)...");
        updateStatus("جاري نسخ الملف الأصلي إلى الذاكرة المؤقتة...");

        new Thread(new Runnable() {
            @Override
            public void run() {
                File tempA = new File(getCacheDir(), "stage_a.zip");
                File tempB = new File(getCacheDir(), "stage_b.zip");
                File initialCopy = new File(getCacheDir(), "input_raw.tmp");

                try {
                    long originalBytes = copyUriToFile(selectedFileUri, initialCopy);
                    if (originalBytes <= 0) {
                        throw new IOException("تعذر قراءة الملف المختار أو حجمه صفر.");
                    }

                    appendLog("الحجم الأصلي: " + formatBytes(originalBytes));

                    File outDir = new File(outDirStr);
                    if (!outDir.exists() && !outDir.mkdirs()) {
                        throw new IOException("تعذر إنشاء مجلد الحفظ: " + outDirStr);
                    }

                    // المرحلة 1: ضغط الملف الأصلي بأقصى مستوى (BEST_COMPRESSION = 9)
                    compressFileToZip(initialCopy, selectedFileName, tempA);
                    if (initialCopy.exists()) initialCopy.delete();

                    long minSizeAchieved = tempA.length();
                    int bestPassNumber = 1;

                    File bestSnapshot = new File(getCacheDir(), "best_snapshot.zip");
                    copyFile(tempA, bestSnapshot);

                    appendLog("الضغطة #1 -> الحجم: " + formatBytes(minSizeAchieved));

                    File currentSrc = tempA;
                    File currentDst = tempB;
                    String innerEntryName = selectedFileName + ".zip";

                    boolean useRamPipeline = (minSizeAchieved <= 12 * 1024 * 1024);

                    if (useRamPipeline) {
                        // تنفيذ فائق السرعة في الذاكرة العشوائية (RAM) لإنجاز 3000 ضغطة في ثوانٍ معدودة
                        byte[] currentData = readFileBytes(currentSrc);
                        byte[] bestData = currentData;

                        for (int pass = 2; pass <= totalPasses; pass++) {
                            byte[] nextData = compressBytesToZip(currentData, innerEntryName);
                            currentData = nextData;

                            if (nextData.length < minSizeAchieved) {
                                minSizeAchieved = nextData.length;
                                bestPassNumber = pass;
                                bestData = nextData;
                            }

                            if (pass % 100 == 0 || pass == totalPasses) {
                                final int p = pass;
                                final long curLen = nextData.length;
                                final long bestLen = minSizeAchieved;
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        progressBar.setProgress(p);
                                        tvStatus.setText("جاري الضغط: " + p + " / " + totalPasses);
                                        tvSizeStats.setText("الحجم الحالي: " + formatBytes(curLen) + " | أصغر حجم تحقق: " + formatBytes(bestLen));
                                    }
                                });
                            }
                            if (pass % 500 == 0 || pass == totalPasses) {
                                appendLog("الضغطة #" + pass + " -> الحجم: " + formatBytes(nextData.length));
                            }
                        }

                        writeBytesToFile(bestSnapshot, bestData);
                        writeBytesToFile(currentSrc, currentData);
                    } else {
                        // معالجة عبر التدفق للملفات الكبيرة جداً
                        for (int pass = 2; pass <= totalPasses; pass++) {
                            compressFileToZip(currentSrc, innerEntryName, currentDst);
                            long newLen = currentDst.length();

                            if (newLen < minSizeAchieved) {
                                minSizeAchieved = newLen;
                                bestPassNumber = pass;
                                copyFile(currentDst, bestSnapshot);
                            }

                            if (pass % 50 == 0 || pass == totalPasses) {
                                final int p = pass;
                                final long curLen = newLen;
                                final long bestLen = minSizeAchieved;
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        progressBar.setProgress(p);
                                        tvStatus.setText("جاري الضغط: " + p + " / " + totalPasses);
                                        tvSizeStats.setText("الحجم الحالي: " + formatBytes(curLen) + " | أصغر حجم تحقق: " + formatBytes(bestLen));
                                    }
                                });
                            }
                            if (pass % 300 == 0 || pass == totalPasses) {
                                appendLog("الضغطة #" + pass + " -> الحجم: " + formatBytes(newLen));
                            }

                            File swap = currentSrc;
                            currentSrc = currentDst;
                            currentDst = swap;
                        }
                    }

                    String baseName = selectedFileName;
                    int dotIdx = baseName.lastIndexOf('.');
                    if (dotIdx > 0) {
                        baseName = baseName.substring(0, dotIdx);
                    }

                    // حفظ الملف النهائي بعد 3000 ضغطة + نسخة أصغر حجم تم الوصول إليه
                    File final3000Zip = new File(outDir, baseName + "_" + totalPasses + "x.zip");
                    File finalOptimalZip = new File(outDir, baseName + "_optimal_min.zip");

                    copyFile(currentSrc, final3000Zip);
                    copyFile(bestSnapshot, finalOptimalZip);

                    long final3000Size = final3000Zip.length();
                    long optimalSize = finalOptimalZip.length();
                    double savedPercent = 0.0;
                    if (originalBytes > 0) {
                        savedPercent = ((double) (originalBytes - optimalSize) / (double) originalBytes) * 100.0;
                    }

                    final String summary = "الحجم الأصلي: " + formatBytes(originalBytes)
                            + "\nأصغر حجم (عند الضغطة #" + bestPassNumber + "): " + formatBytes(optimalSize)
                            + " (نسبة التقليص: " + String.format("%.2f", savedPercent) + "%)"
                            + "\nحجم ملف " + totalPasses + " ضغطة: " + formatBytes(final3000Size);

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            tvSizeStats.setText(summary);
                            tvStatus.setText("اكتملت " + totalPasses + " ضغطة بنجاح!");
                        }
                    });

                    appendLog("-----------------------------------------");
                    appendLog("تم حفظ ملف 3000 ضغطة: " + final3000Zip.getAbsolutePath());
                    appendLog("تم حفظ أصغر نسخة مضغوطة: " + finalOptimalZip.getAbsolutePath());
                    appendLog(summary);

                } catch (Exception e) {
                    appendLog("خطأ: " + e.getMessage());
                    updateStatus("فشلت عملية الضغط");
                } finally {
                    if (tempA.exists()) tempA.delete();
                    if (tempB.exists()) tempB.delete();
                    if (initialCopy.exists()) initialCopy.delete();
                    File bestSnap = new File(getCacheDir(), "best_snapshot.zip");
                    if (bestSnap.exists()) bestSnap.delete();
                    isRunning = false;
                    setUiRunning(false);
                }
            }
        }).start();
    }

    private byte[] compressBytesToZip(byte[] input, String entryName) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(input.length);
        ZipOutputStream zos = new ZipOutputStream(baos);
        zos.setMethod(ZipOutputStream.DEFLATED);
        zos.setLevel(Deflater.BEST_COMPRESSION);
        ZipEntry entry = new ZipEntry(entryName);
        zos.putNextEntry(entry);
        zos.write(input, 0, input.length);
        zos.closeEntry();
        zos.finish();
        zos.close();
        return baos.toByteArray();
    }

    private void compressFileToZip(File sourceFile, String entryName, File destZip) throws IOException {
        ZipOutputStream zos = null;
        BufferedInputStream bis = null;
        try {
            zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(destZip), 65536));
            zos.setMethod(ZipOutputStream.DEFLATED);
            zos.setLevel(Deflater.BEST_COMPRESSION);
            ZipEntry entry = new ZipEntry(entryName);
            zos.putNextEntry(entry);

            bis = new BufferedInputStream(new FileInputStream(sourceFile), 65536);
            byte[] buffer = new byte[65536];
            int len;
            while ((len = bis.read(buffer)) != -1) {
                zos.write(buffer, 0, len);
            }
            zos.closeEntry();
            zos.finish();
            zos.flush();
        } finally {
            if (bis != null) try { bis.close(); } catch (IOException ignored) {}
            if (zos != null) try { zos.close(); } catch (IOException ignored) {}
        }
    }

    private long copyUriToFile(Uri uri, File dest) throws IOException {
        InputStream is = null;
        FileOutputStream fos = null;
        long total = 0;
        try {
            is = getContentResolver().openInputStream(uri);
            if (is == null) return 0;
            fos = new FileOutputStream(dest);
            byte[] buf = new byte[65536];
            int r;
            while ((r = is.read(buf)) != -1) {
                fos.write(buf, 0, r);
                total += r;
            }
            fos.flush();
            return total;
        } finally {
            if (is != null) try { is.close(); } catch (IOException ignored) {}
            if (fos != null) try { fos.close(); } catch (IOException ignored) {}
        }
    }

    private void copyFile(File src, File dst) throws IOException {
        FileInputStream fis = null;
        FileOutputStream fos = null;
        try {
            fis = new FileInputStream(src);
            fos = new FileOutputStream(dst);
            byte[] buf = new byte[65536];
            int r;
            while ((r = fis.read(buf)) != -1) {
                fos.write(buf, 0, r);
            }
            fos.flush();
        } finally {
            if (fis != null) try { fis.close(); } catch (IOException ignored) {}
            if (fos != null) try { fos.close(); } catch (IOException ignored) {}
        }
    }

    private byte[] readFileBytes(File file) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream((int) file.length());
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            byte[] buf = new byte[32768];
            int r;
            while ((r = fis.read(buf)) != -1) {
                baos.write(buf, 0, r);
            }
            return baos.toByteArray();
        } finally {
            if (fis != null) try { fis.close(); } catch (IOException ignored) {}
        }
    }

    private void writeBytesToFile(File file, byte[] data) throws IOException {
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(file);
            fos.write(data);
            fos.flush();
        } finally {
            if (fos != null) try { fos.close(); } catch (IOException ignored) {}
        }
    }

    private String formatBytes(long bytes) {
        if (bytes <= 0) return "0 B";
        final String[] units = new String[]{"B", "KB", "MB", "GB"};
        int digitGroups = (int) (Math.log10(bytes) / Math.log10(1024));
        if (digitGroups >= units.length) digitGroups = units.length - 1;
        return new DecimalFormat("#,##0.##").format(bytes / Math.pow(1024, digitGroups)) + " " + units[digitGroups];
    }

    private void updateStatus(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                tvStatus.setText(text);
            }
        });
    }

    private void appendLog(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                tvLog.append(text + "\n");
            }
        });
    }

    private void setUiRunning(final boolean running) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                btnPickFile.setEnabled(!running);
                btnStartCompress.setEnabled(!running);
                etPassesCount.setEnabled(!running);
                etOutputDir.setEnabled(!running);
            }
        });
    }
}