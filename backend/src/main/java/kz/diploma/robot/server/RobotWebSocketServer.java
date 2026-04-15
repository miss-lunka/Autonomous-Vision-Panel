package kz.diploma.robot.server;

import kz.diploma.robot.model.DetectedObject;
import kz.diploma.robot.model.ProcessingResponse;
import kz.diploma.robot.service.CommandService;
import kz.diploma.robot.service.FrameProcessingService;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

public class RobotWebSocketServer {
    private static final String WEBSOCKET_MAGIC = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final int port;
    private final FrameProcessingService frameProcessingService = new FrameProcessingService();
    private final CommandService commandService = new CommandService();
    private volatile boolean running;
    private ServerSocket serverSocket;
    private Thread acceptThread;

    public RobotWebSocketServer(int port) {
        this.port = port;
    }

    public void start() throws IOException {
        if (running) {
            log("Start skipped: server already running on port " + port);
            return;
        }

        serverSocket = new ServerSocket(port);
        running = true;

        acceptThread = new Thread(this::acceptLoop, "robot-ws-accept");
        acceptThread.setDaemon(false);
        acceptThread.start();

        log("WebSocket server started on ws://localhost:" + port);
    }

    public void stop() throws IOException {
        running = false;
        if (serverSocket != null && !serverSocket.isClosed()) {
            serverSocket.close();
        }
        log("WebSocket server stopped");
    }

    private void acceptLoop() {
        log("Accept loop is running");

        while (running) {
            try {
                Socket socket = serverSocket.accept();
                Thread clientThread = new Thread(() -> handleClient(socket), "robot-ws-client");
                clientThread.setDaemon(true);
                clientThread.start();
            } catch (IOException exception) {
                if (running) {
                    logError("Accept loop failed", exception);
                }
            }
        }
    }

    private void handleClient(Socket socket) {
        String remote = socket.getRemoteSocketAddress() == null ? "unknown" : socket.getRemoteSocketAddress().toString();
        log("Incoming TCP connection: " + remote);

        try (Socket client = socket;
             BufferedInputStream input = new BufferedInputStream(client.getInputStream());
             BufferedOutputStream output = new BufferedOutputStream(client.getOutputStream())) {

            HandshakeRequest handshake = readHandshake(input);
            log("Handshake request received from " + remote + ", resource=" + handshake.resource);

            if (handshake.secWebSocketKey == null || handshake.secWebSocketKey.isBlank()) {
                throw new IOException("Missing Sec-WebSocket-Key header");
            }

            writeHandshakeResponse(output, handshake.secWebSocketKey);
            onOpen(remote, handshake.resource);
            sendJsonFrame(output, createStatusJson("status", "connected", "Клиент қосылды", "original", "", "", "", "", "", "full", "", 0, 0, 0, new ArrayList<>(), null));

            while (running && !client.isClosed()) {
                String message = readTextFrame(input);
                if (message == null) {
                    break;
                }

                if (message.isBlank()) {
                    continue;
                }

                log("Message received from " + remote + ": " + trimMessage(message, 180));
                String responseJson = handleMessage(message);
                if (responseJson != null && !responseJson.isBlank()) {
                    log("Sending response to " + remote + ". jsonLength=" + responseJson.length());
                    sendJsonFrame(output, responseJson);
                    log("Response sent successfully to " + remote);
                }
            }

            onClose(remote, 1000, "Client disconnected");
        } catch (Exception exception) {
            onError(remote, exception);
            onClose(remote, 1006, "Abnormal closure");
        }
    }

    private String handleMessage(String message) {
        try {
            String type = extractJsonString(message, "type");
            if ("frame".equals(type)) {
                String image = extractJsonString(message, "image");
                String mode = extractJsonString(message, "mode");
                boolean liveMode = "live".equalsIgnoreCase(extractJsonString(message, "stream"));
                String requestedProfile = extractJsonString(message, "responseProfile");
                String responseProfile = requestedProfile == null || requestedProfile.isBlank()
                        ? (liveMode ? "light" : "full")
                        : requestedProfile;

                log("Frame message accepted. mode=" + mode
                        + ", liveMode=" + liveMode
                        + ", responseProfile=" + responseProfile
                        + ", imageLength=" + (image == null ? 0 : image.length()));
                log("Frame decode starting. mode=" + mode + ", responseProfile=" + responseProfile);
                ProcessingResponse response = frameProcessingService.processFrame(image, mode, responseProfile);
                log("FrameProcessingService returned. mode=" + response.getMode()
                        + ", responseProfile=" + response.getResponseProfile()
                        + ", objectCount=" + response.getObjectCount()
                        + ", processedImageLength="
                        + (response.getProcessedImage() == null ? 0 : response.getProcessedImage().length()));

                String responseJson = createStatusJson(
                        "frame",
                        response.getStatus(),
                        response.getMessage(),
                        response.getMode(),
                        response.getProcessedImage(),
                        response.getOriginalImage(),
                        response.getMaskImage(),
                        response.getDetectionImage(),
                        response.getMaskWithBoxesImage(),
                        response.getResponseProfile(),
                        response.getRenderedVariant(),
                        response.getObjectCount(),
                        response.getAnalysisWidth(),
                        response.getAnalysisHeight(),
                        response.getObjects(),
                        null
                );
                log("Frame response JSON prepared. mode=" + response.getMode()
                        + ", responseProfile=" + response.getResponseProfile()
                        + ", responseImageLength=" + (response.getProcessedImage() == null ? 0 : response.getProcessedImage().length())
                        + ", jsonLength=" + responseJson.length());
                return responseJson;
            }

            if ("command".equals(type)) {
                String command = extractJsonString(message, "command");
                String resultMessage = commandService.handleCommand(command);
                return createStatusJson(
                        "command",
                        "connected",
                        resultMessage,
                        "original",
                        "",
                        "",
                        "",
                        "",
                        "",
                        "full",
                        "",
                        0,
                        0,
                        0,
                        new ArrayList<>(),
                        command
                );
            }

            return createStatusJson("error", "error", "Белгісіз хабарлама түрі", "original", "", "", "", "", "", "full", "", 0, 0, 0, new ArrayList<>(), null);
        } catch (Exception exception) {
            logError("Failed to handle message", exception);
            return createStatusJson("error", "error", "Хабарламаны өңдеу қатесі: " + safeMessage(exception), "original", "", "", "", "", "", "full", "", 0, 0, 0, new ArrayList<>(), null);
        }
    }

    private HandshakeRequest readHandshake(BufferedInputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int matched = 0;

        while (matched < 4) {
            int next = input.read();
            if (next == -1) {
                throw new IOException("Socket closed during handshake");
            }

            buffer.write(next);

            if ((matched == 0 || matched == 2) && next == '\r') {
                matched++;
            } else if ((matched == 1 || matched == 3) && next == '\n') {
                matched++;
            } else {
                matched = next == '\r' ? 1 : 0;
            }
        }

        String request = buffer.toString(StandardCharsets.UTF_8);
        String[] lines = request.split("\r\n");
        if (lines.length == 0) {
            throw new IOException("Empty handshake request");
        }

        String[] requestLine = lines[0].split(" ");
        String resource = requestLine.length > 1 ? requestLine[1] : "/";
        String key = null;

        for (String line : lines) {
            String lower = line.toLowerCase();
            if (lower.startsWith("sec-websocket-key:")) {
                key = line.substring(line.indexOf(':') + 1).trim();
            }
        }

        return new HandshakeRequest(resource, key);
    }

    private void writeHandshakeResponse(BufferedOutputStream output, String key) throws Exception {
        String accept = generateAcceptKey(key);
        String response = ""
                + "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n"
                + "\r\n";

        output.write(response.getBytes(StandardCharsets.UTF_8));
        output.flush();
    }

    private String generateAcceptKey(String key) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        byte[] hash = digest.digest((key + WEBSOCKET_MAGIC).getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(hash);
    }

    private void sendJsonFrame(BufferedOutputStream output, String message) throws IOException {
        byte[] payload = message.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        frame.write(0x81);

        if (payload.length <= 125) {
            frame.write(payload.length);
        } else if (payload.length <= 65535) {
            frame.write(126);
            frame.write((payload.length >> 8) & 0xFF);
            frame.write(payload.length & 0xFF);
        } else {
            frame.write(127);
            for (int shift = 56; shift >= 0; shift -= 8) {
                frame.write((payload.length >> shift) & 0xFF);
            }
        }

        frame.write(payload);
        output.write(frame.toByteArray());
        output.flush();
    }

    private String readTextFrame(BufferedInputStream input) throws IOException {
        int firstByte = input.read();
        if (firstByte == -1) {
            return null;
        }

        int secondByte = input.read();
        if (secondByte == -1) {
            return null;
        }

        int opcode = firstByte & 0x0F;
        boolean masked = (secondByte & 0x80) != 0;
        long payloadLength = secondByte & 0x7F;

        if (payloadLength == 126) {
            payloadLength = ((input.read() & 0xFF) << 8) | (input.read() & 0xFF);
        } else if (payloadLength == 127) {
            payloadLength = 0;
            for (int index = 0; index < 8; index++) {
                payloadLength = (payloadLength << 8) | (input.read() & 0xFF);
            }
        }

        byte[] mask = new byte[4];
        if (masked) {
            int read = input.read(mask);
            if (read != 4) {
                throw new IOException("Failed to read frame mask");
            }
        }

        if (payloadLength > Integer.MAX_VALUE) {
            throw new IOException("Frame is too large");
        }

        byte[] payload = input.readNBytes((int) payloadLength);
        if (payload.length != payloadLength) {
            throw new IOException("Incomplete frame payload");
        }

        if (masked) {
            for (int index = 0; index < payload.length; index++) {
                payload[index] = (byte) (payload[index] ^ mask[index % 4]);
            }
        }

        if (opcode == 0x8) {
            return null;
        }

        if (opcode == 0x9) {
            return "";
        }

        if (opcode != 0x1) {
            return "";
        }

        return new String(payload, StandardCharsets.UTF_8);
    }

    private String createStatusJson(
            String messageType,
            String status,
            String message,
            String mode,
            String processedImage,
            String originalImage,
            String maskImage,
            String detectionImage,
            String maskWithBoxesImage,
            String responseProfile,
            String renderedVariant,
            int objectCount,
            int analysisWidth,
            int analysisHeight,
            List<DetectedObject> objects,
            String command
    ) {
        StringBuilder builder = new StringBuilder();
        builder.append("{");
        appendJsonField(builder, "messageType", messageType).append(",");
        appendJsonField(builder, "status", status).append(",");
        appendJsonField(builder, "message", message).append(",");
        appendJsonField(builder, "mode", mode).append(",");
        appendJsonField(builder, "processedImage", processedImage).append(",");
        appendJsonField(builder, "originalImage", originalImage).append(",");
        appendJsonField(builder, "maskImage", maskImage).append(",");
        appendJsonField(builder, "detectionImage", detectionImage).append(",");
        appendJsonField(builder, "maskWithBoxesImage", maskWithBoxesImage).append(",");
        appendJsonField(builder, "responseProfile", responseProfile).append(",");
        appendJsonField(builder, "renderedVariant", renderedVariant).append(",");
        builder.append("\"objectCount\":").append(objectCount).append(",");
        builder.append("\"analysisWidth\":").append(analysisWidth).append(",");
        builder.append("\"analysisHeight\":").append(analysisHeight).append(",");
        builder.append("\"objects\":").append(buildObjectsJson(objects));
        if (command != null) {
            builder.append(",");
            appendJsonField(builder, "command", command);
        }
        builder.append("}");
        return builder.toString();
    }

    private String buildObjectsJson(List<DetectedObject> objects) {
        StringBuilder builder = new StringBuilder();
        builder.append("[");
        for (int index = 0; index < objects.size(); index++) {
            DetectedObject object = objects.get(index);
            if (index > 0) {
                builder.append(",");
            }
            builder.append("{")
                    .append("\"x\":").append(object.getX()).append(",")
                    .append("\"y\":").append(object.getY()).append(",")
                    .append("\"width\":").append(object.getWidth()).append(",")
                    .append("\"height\":").append(object.getHeight())
                    .append("}");
        }
        builder.append("]");
        return builder.toString();
    }

    private StringBuilder appendJsonField(StringBuilder builder, String name, String value) {
        builder.append("\"").append(name).append("\":");
        builder.append("\"").append(escapeJson(value == null ? "" : value)).append("\"");
        return builder;
    }

    private String extractJsonString(String json, String fieldName) {
        String pattern = "\"" + fieldName + "\":";
        int start = json.indexOf(pattern);
        if (start < 0) {
            return "";
        }

        int firstQuote = json.indexOf('"', start + pattern.length());
        if (firstQuote < 0) {
            return "";
        }

        StringBuilder result = new StringBuilder();
        boolean escaped = false;
        for (int index = firstQuote + 1; index < json.length(); index++) {
            char current = json.charAt(index);
            if (escaped) {
                result.append(current);
                escaped = false;
                continue;
            }
            if (current == '\\') {
                escaped = true;
                continue;
            }
            if (current == '"') {
                break;
            }
            result.append(current);
        }
        return result.toString();
    }

    private String escapeJson(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private void onOpen(String remote, String resource) {
        log("onOpen called. client=" + remote + ", resource=" + resource);
    }

    private void onClose(String remote, int code, String reason) {
        log("onClose called. client=" + remote + ", code=" + code + ", reason=" + reason);
    }

    private void onError(String remote, Exception exception) {
        logError("onError called for client=" + remote, exception);
    }

    private String safeMessage(Exception exception) {
        if (exception == null || exception.getMessage() == null || exception.getMessage().isBlank()) {
            return "Белгісіз қате";
        }
        return exception.getMessage();
    }

    private void log(String message) {
        System.out.println("[RobotWebSocketServer][" + LocalDateTime.now().format(TIME_FORMAT) + "] " + message);
    }

    private void logError(String message, Exception exception) {
        System.err.println("[RobotWebSocketServer][" + LocalDateTime.now().format(TIME_FORMAT) + "] " + message);
        if (exception != null) {
            exception.printStackTrace(System.err);
        }
    }

    private String trimMessage(String message, int maxLength) {
        if (message == null || message.length() <= maxLength) {
            return message;
        }
        return message.substring(0, maxLength) + "...";
    }

    private record HandshakeRequest(String resource, String secWebSocketKey) {
    }
}
