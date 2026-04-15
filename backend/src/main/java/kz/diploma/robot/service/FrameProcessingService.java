package kz.diploma.robot.service;

import kz.diploma.robot.model.DetectedObject;
import kz.diploma.robot.model.ProcessingResponse;

import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class FrameProcessingService {
    private static final int TARGET_WIDTH = 640;
    private static final int MIN_AREA = 2500;
    private static final int MORPH_RADIUS = 2;
    private static final int OPEN_ITERATIONS = 3;
    private static final int CLOSE_ITERATIONS = 3;
    private static final int MIN_OBJECT_WIDTH = 30;
    private static final int MIN_OBJECT_HEIGHT = 30;
    private static final double SMOOTHING_ALPHA = 0.7;
    private static final int MAX_MISSED_FRAMES = 2;
    private static final double AREA_WEIGHT = 0.35;
    private static final double CENTER_WEIGHT = 0.45;
    private static final double DENSITY_WEIGHT = 0.10;
    private static final double TEMPORAL_WEIGHT = 0.10;
    private static final double BBOX_TRIM_PERCENT = 0.04;
    private static final double BBOX_SHRINK_PERCENT = 0.06;
    private static final float MIN_SATURATION = 0.20f;
    private static final float MIN_BRIGHTNESS = 0.40f;
    private static final int GRAYSCALE_THRESHOLD = 120;
    private static final int LIGHT_TARGET_WIDTH = 480;
    private static final float FULL_JPEG_QUALITY = 0.82f;
    private static final float LIGHT_JPEG_QUALITY = 0.58f;
    private static final double MAX_OBJECT_AREA_RATIO = 0.55;
    private static final double MIN_ASPECT_RATIO = 0.45;
    private static final double MAX_ASPECT_RATIO = 2.20;

    private DetectedObject previousPrimaryObject;
    private int missedDetectionFrames;

    public ProcessingResponse processFrame(String base64Image, String mode, String responseProfile) {
        long startedAt = System.currentTimeMillis();
        String normalizedMode = normalizeMode(mode);
        String normalizedProfile = normalizeProfile(responseProfile);
        log("Frame processing requested. mode=" + normalizedMode + ", responseProfile=" + normalizedProfile);

        log("Decode started");
        BufferedImage source = decodeBase64Image(base64Image);
        log("Decode finished. width=" + source.getWidth() + ", height=" + source.getHeight());

        log("processFrame pipeline started");
        BufferedImage resized = resizeImage(source, TARGET_WIDTH);
        log("Frame prepared. width=" + resized.getWidth() + ", height=" + resized.getHeight());
        log("Center sample HSB: " + describeCentralSamples(resized));

        boolean[][] rawMask = buildMask(resized);
        int rawMaskPixels = countMaskPixels(rawMask);
        log("Mask built. maskPixels=" + rawMaskPixels);

        boolean[][] cleanMask = cleanMask(rawMask);
        int cleanMaskPixels = countMaskPixels(cleanMask);
        DetectionResult detectionResult = detectObjects(cleanMask);
        log("Candidate objects after geometry filter=" + detectionResult.candidates().size());
        List<DetectedObject> objects = selectDetectedObjects(detectionResult.candidates());
        log("Detection summary. componentsBeforeFilter=" + detectionResult.componentCount()
                + ", objectsAfterFilter=" + objects.size()
                + ", cleanMaskPixels=" + cleanMaskPixels
                + ", topAreas=" + detectionResult.topAreas());
        logSelectedObject(objects);

        BufferedImage originalImage = resized;
        BufferedImage maskImage = renderMask(cleanMask);
        BufferedImage detectionImage = renderDetection(resized, objects);
        BufferedImage maskWithBoxesImage = renderMaskWithBoxes(cleanMask, objects);

        BufferedImage outputImage;
        if ("mask".equals(normalizedMode)) {
            outputImage = maskImage;
            log("Mask mode rendered");
        } else if ("mask_boxes".equals(normalizedMode)) {
            outputImage = maskWithBoxesImage;
            log("Mask with boxes mode rendered");
        } else if ("detection".equals(normalizedMode)) {
            outputImage = detectionImage;
            log("Detection mode rendered");
        } else {
            outputImage = originalImage;
            log("Original mode rendered");
        }

        ProcessingResponse response = new ProcessingResponse();
        response.setStatus("connected");
        response.setMode(normalizedMode);
        response.setAnalysisWidth(resized.getWidth());
        response.setAnalysisHeight(resized.getHeight());
        response.setResponseProfile(normalizedProfile);
        response.setRenderedVariant(normalizedMode);
        if ("full".equals(normalizedProfile)) {
            response.setProcessedImage(encodeForProfile(outputImage, normalizedProfile, normalizedMode));
            response.setOriginalImage(encodeToBase64Jpeg(originalImage, FULL_JPEG_QUALITY));
            response.setMaskImage(encodeToBase64Jpeg(maskImage, FULL_JPEG_QUALITY));
            response.setDetectionImage(encodeToBase64Jpeg(detectionImage, FULL_JPEG_QUALITY));
            response.setMaskWithBoxesImage(encodeToBase64Jpeg(maskWithBoxesImage, FULL_JPEG_QUALITY));
        } else if ("overlay".equals(normalizedProfile)) {
            applyRenderedVariant(response, normalizedMode, outputImage);
        }
        response.setObjects(objects);
        response.setObjectCount(objects.size());
        response.setMessage("Кадр сәтті өңделді");
        log("processFrame pipeline finished. objectCount=" + objects.size()
                + ", responseProfile=" + normalizedProfile
                + ", renderedVariant=" + normalizedMode
                + ", processingMs=" + (System.currentTimeMillis() - startedAt));
        return response;
    }

    private String normalizeProfile(String responseProfile) {
        if ("light".equalsIgnoreCase(responseProfile)) {
            return "light";
        }
        if ("overlay".equalsIgnoreCase(responseProfile)) {
            return "overlay";
        }
        if ("meta".equalsIgnoreCase(responseProfile)) {
            return "meta";
        }
        return "full";
    }

    private String encodeForProfile(BufferedImage image, String responseProfile, String mode) {
        if (!"light".equals(responseProfile)) {
            return encodeToBase64Jpeg(image, FULL_JPEG_QUALITY);
        }

        BufferedImage preparedImage = image;
        float quality = FULL_JPEG_QUALITY;

        if ("original".equals(mode) || "detection".equals(mode)) {
            preparedImage = resizeImage(image, LIGHT_TARGET_WIDTH);
            quality = LIGHT_JPEG_QUALITY;
        } else if ("mask".equals(mode) || "mask_boxes".equals(mode)) {
            preparedImage = resizeImage(image, LIGHT_TARGET_WIDTH);
            quality = 0.64f;
        }

        return encodeToBase64Jpeg(preparedImage, quality);
    }

    private void applyRenderedVariant(ProcessingResponse response, String normalizedMode, BufferedImage image) {
        String encodedImage = encodeToBase64Jpeg(image, LIGHT_JPEG_QUALITY);
        if ("mask".equals(normalizedMode)) {
            response.setMaskImage(encodedImage);
            return;
        }
        if ("mask_boxes".equals(normalizedMode)) {
            response.setMaskWithBoxesImage(encodedImage);
            return;
        }
        if ("detection".equals(normalizedMode)) {
            response.setDetectionImage(encodedImage);
            return;
        }
        response.setOriginalImage(encodedImage);
    }

    private BufferedImage decodeBase64Image(String base64Image) {
        if (base64Image == null || base64Image.isBlank()) {
            throw new IllegalArgumentException("Сурет бос келді");
        }

        String normalizedImage = base64Image.contains(",")
                ? base64Image.substring(base64Image.indexOf(',') + 1)
                : base64Image;

        try {
            byte[] imageBytes = Base64.getDecoder().decode(normalizedImage);
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(imageBytes));
            if (image == null) {
                throw new IllegalArgumentException("JPEG декодтау мүмкін болмады");
            }
            return ensureRgbImage(image);
        } catch (IllegalArgumentException | IOException exception) {
            throw new IllegalArgumentException("Суретті декодтау қатесі: " + exception.getMessage(), exception);
        }
    }

    private BufferedImage ensureRgbImage(BufferedImage source) {
        if (source.getType() == BufferedImage.TYPE_INT_RGB) {
            return source;
        }

        BufferedImage converted = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = converted.createGraphics();
        graphics.drawImage(source, 0, 0, null);
        graphics.dispose();
        return converted;
    }

    private BufferedImage resizeImage(BufferedImage source, int targetWidth) {
        if (source.getWidth() <= targetWidth) {
            return source;
        }

        double scale = (double) targetWidth / source.getWidth();
        int targetHeight = (int) Math.round(source.getHeight() * scale);
        BufferedImage resized = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = resized.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        graphics.dispose();
        return resized;
    }

    private boolean[][] buildMask(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        boolean[][] mask = new boolean[height][width];

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int rgb = image.getRGB(x, y);
                int red = (rgb >> 16) & 0xFF;
                int green = (rgb >> 8) & 0xFF;
                int blue = rgb & 0xFF;

                float[] hsv = Color.RGBtoHSB(red, green, blue, null);
                int grayscale = (int) Math.round((0.299 * red) + (0.587 * green) + (0.114 * blue));

                boolean colorMask = hsv[1] >= MIN_SATURATION
                        && hsv[2] >= MIN_BRIGHTNESS;

                boolean grayscaleMask = grayscale >= GRAYSCALE_THRESHOLD;

                mask[y][x] = colorMask || grayscaleMask;
            }
        }

        return mask;
    }

    private boolean[][] cleanMask(boolean[][] mask) {
        boolean[][] result = mask;
        for (int index = 0; index < OPEN_ITERATIONS; index++) {
            result = openMask(result);
        }
        for (int index = 0; index < CLOSE_ITERATIONS; index++) {
            result = closeMask(result);
        }
        return result;
    }

    private boolean[][] openMask(boolean[][] mask) {
        return dilate(erode(mask, MORPH_RADIUS), MORPH_RADIUS);
    }

    private boolean[][] closeMask(boolean[][] mask) {
        return erode(dilate(mask, MORPH_RADIUS), MORPH_RADIUS);
    }

    private boolean[][] erode(boolean[][] source, int radius) {
        int height = source.length;
        int width = source[0].length;
        boolean[][] result = new boolean[height][width];

        for (int y = radius; y < height - radius; y++) {
            for (int x = radius; x < width - radius; x++) {
                boolean keep = true;
                for (int ky = -radius; ky <= radius && keep; ky++) {
                    for (int kx = -radius; kx <= radius; kx++) {
                        if (!source[y + ky][x + kx]) {
                            keep = false;
                            break;
                        }
                    }
                }
                result[y][x] = keep;
            }
        }

        return result;
    }

    private boolean[][] dilate(boolean[][] source, int radius) {
        int height = source.length;
        int width = source[0].length;
        boolean[][] result = new boolean[height][width];

        for (int y = radius; y < height - radius; y++) {
            for (int x = radius; x < width - radius; x++) {
                boolean fill = false;
                for (int ky = -radius; ky <= radius && !fill; ky++) {
                    for (int kx = -radius; kx <= radius; kx++) {
                        if (source[y + ky][x + kx]) {
                            fill = true;
                            break;
                        }
                    }
                }
                result[y][x] = fill;
            }
        }

        return result;
    }

    private DetectionResult detectObjects(boolean[][] mask) {
        int height = mask.length;
        int width = mask[0].length;
        boolean[][] visited = new boolean[height][width];
        List<DetectedCandidate> candidates = new ArrayList<>();
        List<Integer> componentAreas = new ArrayList<>();
        int componentCount = 0;

        int[] dx = {-1, 0, 1, -1, 1, -1, 0, 1};
        int[] dy = {-1, -1, -1, 0, 0, 1, 1, 1};

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (!mask[y][x] || visited[y][x]) {
                    continue;
                }

                int minX = x;
                int minY = y;
                int maxX = x;
                int maxY = y;
                int area = 0;
                componentCount++;
                List<Integer> xCoordinates = new ArrayList<>();
                List<Integer> yCoordinates = new ArrayList<>();

                ArrayDeque<int[]> queue = new ArrayDeque<>();
                queue.add(new int[]{x, y});
                visited[y][x] = true;

                while (!queue.isEmpty()) {
                    int[] point = queue.removeFirst();
                    int currentX = point[0];
                    int currentY = point[1];
                    area++;
                    xCoordinates.add(currentX);
                    yCoordinates.add(currentY);

                    minX = Math.min(minX, currentX);
                    minY = Math.min(minY, currentY);
                    maxX = Math.max(maxX, currentX);
                    maxY = Math.max(maxY, currentY);

                    for (int index = 0; index < dx.length; index++) {
                        int nextX = currentX + dx[index];
                        int nextY = currentY + dy[index];
                        if (nextX < 0 || nextY < 0 || nextX >= width || nextY >= height) {
                            continue;
                        }
                        if (visited[nextY][nextX] || !mask[nextY][nextX]) {
                            continue;
                        }
                        visited[nextY][nextX] = true;
                        queue.addLast(new int[]{nextX, nextY});
                    }
                }

                componentAreas.add(area);

                int objectWidth = maxX - minX + 1;
                int objectHeight = maxY - minY + 1;

                if (area < MIN_AREA || objectWidth < MIN_OBJECT_WIDTH || objectHeight < MIN_OBJECT_HEIGHT) {
                    continue;
                }

                BoundingBox refinedBox = refineBoundingBox(xCoordinates, yCoordinates, width, height);
                if (refinedBox.width() < MIN_OBJECT_WIDTH || refinedBox.height() < MIN_OBJECT_HEIGHT) {
                    continue;
                }

                int refinedArea = refinedBox.width() * refinedBox.height();
                double areaRatio = refinedArea / (double) Math.max(1, width * height);
                double aspectRatio = refinedBox.width() / (double) Math.max(1, refinedBox.height());

                if (areaRatio > MAX_OBJECT_AREA_RATIO) {
                    log("Candidate rejected as background-like. areaRatio=" + round3((float) areaRatio)
                            + ", x=" + refinedBox.x()
                            + ", y=" + refinedBox.y()
                            + ", width=" + refinedBox.width()
                            + ", height=" + refinedBox.height());
                    continue;
                }

                if (aspectRatio < MIN_ASPECT_RATIO || aspectRatio > MAX_ASPECT_RATIO) {
                    log("Candidate rejected by aspect ratio. aspectRatio=" + round3((float) aspectRatio)
                            + ", x=" + refinedBox.x()
                            + ", y=" + refinedBox.y()
                            + ", width=" + refinedBox.width()
                            + ", height=" + refinedBox.height());
                    continue;
                }

                int keptPixels = countPixelsInsideBox(xCoordinates, yCoordinates, refinedBox);
                double density = keptPixels / (double) Math.max(1, refinedBox.width() * refinedBox.height());
                candidates.add(new DetectedCandidate(
                        new DetectedObject(refinedBox.x(), refinedBox.y(), refinedBox.width(), refinedBox.height()),
                        keptPixels,
                        density
                ));
            }
        }

        candidates.sort(Comparator.comparingInt((DetectedCandidate candidate) -> areaOf(candidate.object())).reversed());

        componentAreas.sort(Comparator.reverseOrder());
        List<Integer> topAreas = componentAreas.size() > 10
                ? new ArrayList<>(componentAreas.subList(0, 10))
                : new ArrayList<>(componentAreas);

        return new DetectionResult(componentCount, candidates, topAreas);
    }

    private List<DetectedObject> selectDetectedObjects(List<DetectedCandidate> candidates) {
        if (candidates.isEmpty()) {
            previousPrimaryObject = null;
            missedDetectionFrames = 0;
            return new ArrayList<>();
        }

        List<DetectedObject> objects = new ArrayList<>();
        for (DetectedCandidate candidate : candidates) {
            objects.add(copyObject(candidate.object()));
        }

        log("All detected objects selected. count=" + objects.size());
        previousPrimaryObject = null;
        missedDetectionFrames = 0;
        return objects;
    }

    private DetectedObject selectPrimaryCandidate(List<DetectedCandidate> candidates, int frameWidth, int frameHeight) {
        double maxArea = 1.0;
        for (DetectedCandidate candidate : candidates) {
            maxArea = Math.max(maxArea, areaOf(candidate.object()));
        }

        double frameDiagonal = Math.hypot(frameWidth, frameHeight);
        DetectedCandidate bestCandidate = candidates.get(0);
        double bestScore = Double.NEGATIVE_INFINITY;

        for (DetectedCandidate candidate : candidates) {
            double areaScore = areaOf(candidate.object()) / maxArea;
            double densityScore = candidate.density();
            double centerDistance = distanceToFrameCenter(candidate.object(), frameWidth, frameHeight);
            double centerScore = 1.0 - Math.min(centerDistance / frameDiagonal, 1.0);
            double temporalScore = 0.0;
            double temporalDistance = 0.0;

            if (previousPrimaryObject != null) {
                temporalDistance = distanceBetweenCenters(previousPrimaryObject, candidate.object());
                temporalScore = 1.0 - Math.min(temporalDistance / frameDiagonal, 1.0);
            }

            double totalScore = (areaScore * AREA_WEIGHT)
                    + (centerScore * CENTER_WEIGHT)
                    + (densityScore * DENSITY_WEIGHT)
                    + (temporalScore * TEMPORAL_WEIGHT);

            log("Candidate score. area=" + areaOf(candidate.object())
                    + ", areaScore=" + round3((float) areaScore)
                    + ", density=" + round3((float) densityScore)
                    + ", centerDistance=" + round3((float) centerDistance)
                    + ", centerScore=" + round3((float) centerScore)
                    + ", temporalDistance=" + round3((float) temporalDistance)
                    + ", temporalScore=" + round3((float) temporalScore)
                    + ", totalScore=" + round3((float) totalScore)
                    + ", x=" + candidate.object().getX()
                    + ", y=" + candidate.object().getY()
                    + ", width=" + candidate.object().getWidth()
                    + ", height=" + candidate.object().getHeight());

            if (totalScore > bestScore) {
                bestScore = totalScore;
                bestCandidate = candidate;
            }
        }

        log("Primary candidate chosen with center-aware score. area=" + areaOf(bestCandidate.object())
                + ", density=" + round3((float) bestCandidate.density())
                + ", score=" + round3((float) bestScore));
        return bestCandidate.object();
    }

    private BufferedImage renderMask(boolean[][] mask) {
        int height = mask.length;
        int width = mask[0].length;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, mask[y][x] ? 0xFFFFFF : 0x000000);
            }
        }

        return image;
    }

    private BufferedImage renderDetection(BufferedImage original, List<DetectedObject> objects) {
        BufferedImage image = new BufferedImage(original.getWidth(), original.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.drawImage(original, 0, 0, null);
        graphics.setColor(Color.GREEN);
        graphics.setStroke(new BasicStroke(2f));

        for (DetectedObject object : objects) {
            graphics.drawRect(object.getX(), object.getY(), object.getWidth(), object.getHeight());
        }

        graphics.dispose();
        return image;
    }

    private BufferedImage renderMaskWithBoxes(boolean[][] mask, List<DetectedObject> objects) {
        BufferedImage image = renderMask(mask);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.GREEN);
        graphics.setStroke(new BasicStroke(2f));

        for (DetectedObject object : objects) {
            graphics.drawRect(object.getX(), object.getY(), object.getWidth(), object.getHeight());
        }

        graphics.dispose();
        return image;
    }

    private String encodeToBase64Jpeg(BufferedImage image, float quality) {
        try {
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
            MemoryCacheImageOutputStream imageOutputStream = new MemoryCacheImageOutputStream(outputStream);
            writer.setOutput(imageOutputStream);

            ImageWriteParam writeParam = writer.getDefaultWriteParam();
            if (writeParam.canWriteCompressed()) {
                writeParam.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                writeParam.setCompressionQuality(quality);
            }

            writer.write(null, new javax.imageio.IIOImage(image, null, null), writeParam);
            imageOutputStream.close();
            writer.dispose();
            return Base64.getEncoder().encodeToString(outputStream.toByteArray());
        } catch (IOException exception) {
            throw new IllegalStateException("JPEG кодтау қатесі: " + exception.getMessage(), exception);
        }
    }

    private String normalizeMode(String mode) {
        if (mode == null || mode.isBlank()) {
            return "original";
        }

        String normalized = mode.trim().toLowerCase();
        if (normalized.equals("original") || normalized.equals("mask") || normalized.equals("mask_boxes") || normalized.equals("detection")) {
            return normalized;
        }
        return "original";
    }

    private void log(String message) {
        System.out.println("[FrameProcessingService] " + message);
    }

    private void logSelectedObject(List<DetectedObject> objects) {
        if (objects.isEmpty()) {
            log("Detected objects: none");
            return;
        }

        StringBuilder builder = new StringBuilder();
        builder.append("Detected objects: count=").append(objects.size());
        for (int index = 0; index < objects.size(); index++) {
            DetectedObject object = objects.get(index);
            int area = object.getWidth() * object.getHeight();
            builder.append(" | #").append(index + 1)
                    .append(" area=").append(area)
                    .append(" x=").append(object.getX())
                    .append(" y=").append(object.getY())
                    .append(" width=").append(object.getWidth())
                    .append(" height=").append(object.getHeight());
        }
        log(builder.toString());
    }

    private String describeCentralSamples(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();

        int[][] samplePoints = new int[][]{
                {width / 2, height / 2},
                {width / 2 - Math.max(1, width / 10), height / 2},
                {width / 2 + Math.max(1, width / 10), height / 2},
                {width / 2, height / 2 - Math.max(1, height / 10)},
                {width / 2, height / 2 + Math.max(1, height / 10)}
        };

        List<String> samples = new ArrayList<>();
        for (int[] point : samplePoints) {
            int x = clamp(point[0], 0, width - 1);
            int y = clamp(point[1], 0, height - 1);
            int rgb = image.getRGB(x, y);
            int red = (rgb >> 16) & 0xFF;
            int green = (rgb >> 8) & 0xFF;
            int blue = rgb & 0xFF;
            float[] hsb = Color.RGBtoHSB(red, green, blue, null);
            samples.add("(" + x + "," + y + "):"
                    + "h=" + round3(hsb[0])
                    + ",s=" + round3(hsb[1])
                    + ",b=" + round3(hsb[2])
                    + ",rgb=" + red + "/" + green + "/" + blue);
        }
        return String.join(" | ", samples);
    }

    private int countMaskPixels(boolean[][] mask) {
        int count = 0;
        for (boolean[] row : mask) {
            for (boolean pixel : row) {
                if (pixel) {
                    count++;
                }
            }
        }
        return count;
    }

    private BoundingBox refineBoundingBox(List<Integer> xCoordinates, List<Integer> yCoordinates, int frameWidth, int frameHeight) {
        List<Integer> sortedX = new ArrayList<>(xCoordinates);
        List<Integer> sortedY = new ArrayList<>(yCoordinates);
        Collections.sort(sortedX);
        Collections.sort(sortedY);

        int trimCountX = (int) Math.floor(sortedX.size() * BBOX_TRIM_PERCENT);
        int trimCountY = (int) Math.floor(sortedY.size() * BBOX_TRIM_PERCENT);
        int maxTrimX = Math.max(0, (sortedX.size() - 2) / 2);
        int maxTrimY = Math.max(0, (sortedY.size() - 2) / 2);
        trimCountX = Math.min(trimCountX, maxTrimX);
        trimCountY = Math.min(trimCountY, maxTrimY);

        int minX = sortedX.get(trimCountX);
        int maxX = sortedX.get(sortedX.size() - 1 - trimCountX);
        int minY = sortedY.get(trimCountY);
        int maxY = sortedY.get(sortedY.size() - 1 - trimCountY);

        int width = Math.max(1, maxX - minX + 1);
        int height = Math.max(1, maxY - minY + 1);
        int shrinkX = (int) Math.floor(width * BBOX_SHRINK_PERCENT);
        int shrinkY = (int) Math.floor(height * BBOX_SHRINK_PERCENT);

        minX = clamp(minX + shrinkX, 0, frameWidth - 1);
        maxX = clamp(maxX - shrinkX, minX, frameWidth - 1);
        minY = clamp(minY + shrinkY, 0, frameHeight - 1);
        maxY = clamp(maxY - shrinkY, minY, frameHeight - 1);

        return new BoundingBox(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    private int countPixelsInsideBox(List<Integer> xCoordinates, List<Integer> yCoordinates, BoundingBox box) {
        int count = 0;
        int maxX = box.x() + box.width() - 1;
        int maxY = box.y() + box.height() - 1;

        for (int index = 0; index < xCoordinates.size(); index++) {
            int x = xCoordinates.get(index);
            int y = yCoordinates.get(index);
            if (x >= box.x() && x <= maxX && y >= box.y() && y <= maxY) {
                count++;
            }
        }
        return count;
    }

    private int areaOf(DetectedObject object) {
        return object.getWidth() * object.getHeight();
    }

    private double distanceBetweenCenters(DetectedObject first, DetectedObject second) {
        double firstCenterX = first.getX() + (first.getWidth() / 2.0);
        double firstCenterY = first.getY() + (first.getHeight() / 2.0);
        double secondCenterX = second.getX() + (second.getWidth() / 2.0);
        double secondCenterY = second.getY() + (second.getHeight() / 2.0);
        return Math.hypot(firstCenterX - secondCenterX, firstCenterY - secondCenterY);
    }

    private double distanceToFrameCenter(DetectedObject object, int frameWidth, int frameHeight) {
        double objectCenterX = object.getX() + (object.getWidth() / 2.0);
        double objectCenterY = object.getY() + (object.getHeight() / 2.0);
        double frameCenterX = frameWidth / 2.0;
        double frameCenterY = frameHeight / 2.0;
        return Math.hypot(objectCenterX - frameCenterX, objectCenterY - frameCenterY);
    }

    private int smoothValue(int previousValue, int currentValue) {
        return (int) Math.round((SMOOTHING_ALPHA * previousValue) + ((1.0 - SMOOTHING_ALPHA) * currentValue));
    }

    private DetectedObject copyObject(DetectedObject object) {
        return new DetectedObject(object.getX(), object.getY(), object.getWidth(), object.getHeight());
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private String round3(float value) {
        return String.format("%.3f", value);
    }

    private record DetectionResult(int componentCount, List<DetectedCandidate> candidates, List<Integer> topAreas) {
    }

    private record DetectedCandidate(DetectedObject object, int keptPixels, double density) {
    }

    private record BoundingBox(int x, int y, int width, int height) {
    }
}
