const { app, BrowserWindow, session, systemPreferences } = require('electron');
const http = require('http');
const fs = require('fs');
const path = require('path');

const FRONTEND_PORT = 3001;
const FRONTEND_DIR = path.join(__dirname, 'frontend');

let mainWindow = null;
let staticServer = null;

function getContentType(filePath) {
    const extension = path.extname(filePath).toLowerCase();

    if (extension === '.html') {
        return 'text/html; charset=utf-8';
    }
    if (extension === '.css') {
        return 'text/css; charset=utf-8';
    }
    if (extension === '.js') {
        return 'application/javascript; charset=utf-8';
    }
    if (extension === '.json') {
        return 'application/json; charset=utf-8';
    }
    if (extension === '.png') {
        return 'image/png';
    }
    if (extension === '.jpg' || extension === '.jpeg') {
        return 'image/jpeg';
    }
    if (extension === '.svg') {
        return 'image/svg+xml';
    }

    return 'application/octet-stream';
}

function createStaticServer() {
    return http.createServer((request, response) => {
        const requestPath = request.url === '/' ? '/index.html' : request.url;
        const safePath = path.normalize(requestPath).replace(/^(\.\.[/\\])+/, '');
        const filePath = path.join(FRONTEND_DIR, safePath);

        if (!filePath.startsWith(FRONTEND_DIR)) {
            response.writeHead(403, { 'Content-Type': 'text/plain; charset=utf-8' });
            response.end('Forbidden');
            return;
        }

        fs.readFile(filePath, (error, content) => {
            if (error) {
                const statusCode = error.code === 'ENOENT' ? 404 : 500;
                response.writeHead(statusCode, { 'Content-Type': 'text/plain; charset=utf-8' });
                response.end(statusCode === 404 ? 'Not Found' : 'Internal Server Error');
                return;
            }

            response.writeHead(200, { 'Content-Type': getContentType(filePath) });
            response.end(content);
        });
    });
}

function startFrontendServer() {
    return new Promise((resolve, reject) => {
        staticServer = createStaticServer();
        staticServer.once('error', reject);
        staticServer.listen(FRONTEND_PORT, '127.0.0.1', () => {
            console.log(`Electron frontend server started on http://localhost:${FRONTEND_PORT}`);
            resolve();
        });
    });
}

function stopFrontendServer() {
    if (!staticServer) {
        return;
    }

    staticServer.close();
    staticServer = null;
}

async function requestCameraAccess() {
    if (process.platform !== 'darwin') {
        return;
    }

    try {
        const status = systemPreferences.getMediaAccessStatus('camera');
        if (status !== 'granted') {
            await systemPreferences.askForMediaAccess('camera');
        }
    } catch (error) {
        console.warn(`Camera permission request failed: ${error.message}`);
    }
}

function configurePermissions() {
    session.defaultSession.setPermissionRequestHandler((webContents, permission, callback) => {
        if (permission === 'media' || permission === 'camera' || permission === 'microphone') {
            callback(true);
            return;
        }

        callback(false);
    });
}

function createWindow() {
    mainWindow = new BrowserWindow({
        width: 1440,
        height: 920,
        minWidth: 1180,
        minHeight: 760,
        backgroundColor: '#05080d',
        autoHideMenuBar: true,
        webPreferences: {
            contextIsolation: true,
            nodeIntegration: false,
            sandbox: false
        }
    });

    mainWindow.loadURL(`http://localhost:${FRONTEND_PORT}`);

    mainWindow.on('closed', () => {
        mainWindow = null;
    });
}

app.whenReady().then(async () => {
    configurePermissions();
    await requestCameraAccess();
    await startFrontendServer();
    createWindow();

    app.on('activate', () => {
        if (BrowserWindow.getAllWindows().length === 0) {
            createWindow();
        }
    });
}).catch((error) => {
    console.error(`Electron startup failed: ${error.message}`);
    app.quit();
});

app.on('window-all-closed', () => {
    if (process.platform !== 'darwin') {
        app.quit();
    }
});

app.on('before-quit', () => {
    stopFrontendServer();
});
