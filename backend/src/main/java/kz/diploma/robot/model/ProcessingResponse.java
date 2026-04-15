package kz.diploma.robot.model;

import java.util.ArrayList;
import java.util.List;

public class ProcessingResponse {
    private String status;
    private String mode;
    private String processedImage;
    private String originalImage;
    private String maskImage;
    private String detectionImage;
    private String maskWithBoxesImage;
    private String responseProfile;
    private String renderedVariant;
    private List<DetectedObject> objects = new ArrayList<>();
    private int objectCount;
    private int analysisWidth;
    private int analysisHeight;
    private String message;

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public String getProcessedImage() {
        return processedImage;
    }

    public void setProcessedImage(String processedImage) {
        this.processedImage = processedImage;
    }

    public String getOriginalImage() {
        return originalImage;
    }

    public void setOriginalImage(String originalImage) {
        this.originalImage = originalImage;
    }

    public String getMaskImage() {
        return maskImage;
    }

    public void setMaskImage(String maskImage) {
        this.maskImage = maskImage;
    }

    public String getDetectionImage() {
        return detectionImage;
    }

    public void setDetectionImage(String detectionImage) {
        this.detectionImage = detectionImage;
    }

    public String getMaskWithBoxesImage() {
        return maskWithBoxesImage;
    }

    public void setMaskWithBoxesImage(String maskWithBoxesImage) {
        this.maskWithBoxesImage = maskWithBoxesImage;
    }

    public String getResponseProfile() {
        return responseProfile;
    }

    public void setResponseProfile(String responseProfile) {
        this.responseProfile = responseProfile;
    }

    public String getRenderedVariant() {
        return renderedVariant;
    }

    public void setRenderedVariant(String renderedVariant) {
        this.renderedVariant = renderedVariant;
    }

    public List<DetectedObject> getObjects() {
        return objects;
    }

    public void setObjects(List<DetectedObject> objects) {
        this.objects = objects;
    }

    public int getObjectCount() {
        return objectCount;
    }

    public void setObjectCount(int objectCount) {
        this.objectCount = objectCount;
    }

    public int getAnalysisWidth() {
        return analysisWidth;
    }

    public void setAnalysisWidth(int analysisWidth) {
        this.analysisWidth = analysisWidth;
    }

    public int getAnalysisHeight() {
        return analysisHeight;
    }

    public void setAnalysisHeight(int analysisHeight) {
        this.analysisHeight = analysisHeight;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
