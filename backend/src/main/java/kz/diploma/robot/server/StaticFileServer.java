package kz.diploma.robot.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;

public class StaticFileServer {
    private final HttpServer httpServer;
    private final Path frontendDirectory;

    public StaticFileServer(int port, Path frontendDirectory) throws IOException {
        this.httpServer = HttpServer.create(new InetSocketAddress(port), 0);
        this.frontendDirectory = frontendDirectory;
        this.httpServer.createContext("/", new FrontendHandler());
    }

    public void start() {
        httpServer.start();
        System.out.println("HTTP server started on port: " + httpServer.getAddress().getPort());
    }

    private class FrontendHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String requestPath = exchange.getRequestURI().getPath();
            String normalizedPath = requestPath.equals("/") ? "/index.html" : requestPath;
            Path filePath = frontendDirectory.resolve("." + normalizedPath).normalize();

            if (!filePath.startsWith(frontendDirectory) || !Files.exists(filePath) || Files.isDirectory(filePath)) {
                byte[] response = "404 Not Found".getBytes();
                exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
                exchange.sendResponseHeaders(404, response.length);
                try (OutputStream outputStream = exchange.getResponseBody()) {
                    outputStream.write(response);
                }
                return;
            }

            byte[] fileBytes = Files.readAllBytes(filePath);
            exchange.getResponseHeaders().set("Content-Type", contentType(filePath));
            exchange.sendResponseHeaders(200, fileBytes.length);
            try (OutputStream outputStream = exchange.getResponseBody()) {
                outputStream.write(fileBytes);
            }
        }

        private String contentType(Path filePath) {
            String fileName = filePath.getFileName().toString().toLowerCase();
            if (fileName.endsWith(".html")) {
                return "text/html; charset=utf-8";
            }
            if (fileName.endsWith(".css")) {
                return "text/css; charset=utf-8";
            }
            if (fileName.endsWith(".js")) {
                return "application/javascript; charset=utf-8";
            }
            return "application/octet-stream";
        }
    }
}
