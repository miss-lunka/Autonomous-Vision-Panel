package kz.diploma.robot;

import kz.diploma.robot.server.RobotWebSocketServer;
import kz.diploma.robot.server.StaticFileServer;

import java.net.BindException;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;

public class RobotControlApplication {
    public static void main(String[] args) throws Exception {
        int httpPort = 8080;
        int websocketPort = 8081;
        Path frontendDirectory = Path.of("frontend").toAbsolutePath().normalize();

        System.out.println("==================================================");
        System.out.println("MVP BACKEND START");
        System.out.println("PID: " + ProcessHandle.current().pid());
        System.out.println("Frontend directory: " + frontendDirectory);
        System.out.println("Expected HTTP URL: http://localhost:" + httpPort);
        System.out.println("Expected WebSocket URL: ws://localhost:" + websocketPort);
        System.out.println("==================================================");

        StaticFileServer staticFileServer;
        RobotWebSocketServer webSocketServer;

        try {
            staticFileServer = new StaticFileServer(httpPort, frontendDirectory);
            staticFileServer.start();

            webSocketServer = new RobotWebSocketServer(websocketPort);
            webSocketServer.start();
        } catch (BindException exception) {
            System.err.println("FATAL: Failed to bind HTTP or WebSocket port.");
            System.err.println("Check that ports " + httpPort + " and " + websocketPort + " are free.");
            throw exception;
        }

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("Shutdown signal received");
            try {
                webSocketServer.stop();
            } catch (Exception exception) {
                exception.printStackTrace(System.err);
            }
        }));

        System.out.println("BACKEND READY");
        System.out.println("WebSocket server started on ws://localhost:" + websocketPort);
        System.out.println("Waiting for WebSocket connections...");

        new CountDownLatch(1).await();
    }
}
