package uz.sarala.app;

import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

import org.tensorflow.lite.DataType;
import org.tensorflow.lite.Interpreter;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

final class WasteClassifier implements AutoCloseable {
    private static final int SIZE = 224;
    private static final int FEATURES = 1000;
    private static final float[] RGB_MEAN = {0.485f, 0.456f, 0.406f};
    private static final float[] RGB_STD = {0.229f, 0.224f, 0.225f};
    private final Interpreter interpreter;
    private final List<Material> labels;
    private final float[][] head;

    WasteClassifier(AssetManager assets) throws IOException {
        labels = new ArrayList<>();
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(
                assets.open("labels.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = lines.readLine()) != null) {
                labels.add(Material.valueOf(line.toUpperCase(java.util.Locale.ROOT)));
            }
        }
        if (labels.size() != Material.values().length) {
            throw new IOException("Model labels do not match the materials");
        }
        head = new float[labels.size()][FEATURES + 1];
        try (DataInputStream weights = new DataInputStream(assets.open("head.bin"))) {
            for (float[] material : head) {
                for (int index = 0; index < material.length; index++) {
                    material[index] = weights.readFloat();
                }
            }
            if (weights.read() != -1) throw new IOException("Unexpected head length");
        }
        try (AssetFileDescriptor model = assets.openFd("sarala.tflite");
                FileInputStream file = new FileInputStream(model.getFileDescriptor())) {
            ByteBuffer mapped = file.getChannel().map(
                    FileChannel.MapMode.READ_ONLY, model.getStartOffset(), model.getLength());
            int threads = Math.min(4, Runtime.getRuntime().availableProcessors());
            interpreter = new Interpreter(mapped, new Interpreter.Options().setNumThreads(threads));
        }
        if (interpreter.getInputTensor(0).dataType() != DataType.FLOAT32
                || interpreter.getOutputTensor(0).dataType() != DataType.FLOAT32
                || !Arrays.equals(interpreter.getInputTensor(0).shape(), new int[]{1, 3, SIZE, SIZE})
                || !Arrays.equals(interpreter.getOutputTensor(0).shape(), new int[]{1, FEATURES})) {
            interpreter.close();
            throw new IOException("Unexpected model input or output");
        }
    }

    List<Prediction> classify(Bitmap photo) {
        int side = Math.min(photo.getWidth(), photo.getHeight());
        int left = (photo.getWidth() - side) / 2;
        int top = (photo.getHeight() - side) / 2;
        Bitmap crop = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(crop);
        canvas.drawColor(android.graphics.Color.WHITE);
        canvas.drawBitmap(photo, new Rect(left, top, left + side, top + side),
                new Rect(0, 0, SIZE, SIZE), new Paint(Paint.FILTER_BITMAP_FLAG));
        int[] pixels = new int[SIZE * SIZE];
        crop.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE);
        crop.recycle();
        ByteBuffer input = ByteBuffer.allocateDirect(pixels.length * 3 * Float.BYTES)
                .order(ByteOrder.nativeOrder());
        for (int channel = 0; channel < RGB_MEAN.length; channel++) {
            int shift = 16 - 8 * channel;
            for (int pixel : pixels) {
                float component = ((pixel >> shift) & 255) / 255f;
                input.putFloat((component - RGB_MEAN[channel]) / RGB_STD[channel]);
            }
        }
        input.rewind();
        float[][] features = new float[1][FEATURES];
        interpreter.run(input, features);
        double[] logits = new double[labels.size()];
        double maximum = Double.NEGATIVE_INFINITY;
        for (int index = 0; index < logits.length; index++) {
            float[] weights = head[index];
            double logit = weights[0];
            for (int feature = 0; feature < FEATURES; feature++) {
                logit += (double) features[0][feature] * weights[feature + 1];
            }
            logits[index] = logit;
            maximum = Math.max(maximum, logit);
        }
        double total = 0;
        for (int index = 0; index < logits.length; index++) {
            logits[index] = Math.exp(logits[index] - maximum);
            total += logits[index];
        }
        List<Prediction> predictions = new ArrayList<>(labels.size());
        for (int index = 0; index < labels.size(); index++) {
            float score = (float) (logits[index] / total);
            if (!Float.isFinite(score) || score < 0 || score > 1) {
                throw new IllegalStateException("Invalid model score");
            }
            predictions.add(new Prediction(labels.get(index), score));
        }
        predictions.sort(Comparator.comparingDouble(Prediction::score).reversed());
        return predictions;
    }

    @Override public void close() {
        interpreter.close();
    }

    record Prediction(Material material, float score) {}

    enum Material {
        CARDBOARD("Karton", "Qutilarni yassilang. Quruq va toza kartonni karton qabul qiladigan joyga topshiring."),
        GLASS("Shisha", "Idishni bo‘shating. Shisha idishlarni mahalliy shisha qabul punktiga topshiring."),
        METAL("Metall", "Metall idishni bo‘shating va chaying. Metall qabul punktining talablarini tekshiring."),
        PAPER("Qog‘oz", "Quruq va toza qog‘ozni qog‘oz chiqindilari uchun ajrating."),
        PLASTIC("Plastik", "Idishni bo‘shating va chaying. Qabul punkti idishdagi plastik kodini qabul qilishini tekshiring."),
        TRASH("Boshqa chiqindi", "Materialni qo‘lda aniqlang. Batareya, elektronika va kimyoviy chiqindilarni alohida topshiring.");

        final String label;
        final String advice;

        Material(String label, String advice) {
            this.label = label;
            this.advice = advice;
        }
    }
}
