const wsAddressInput = document.getElementById('wsAddress');
const connectButton = document.getElementById('connectButton');
const disconnectButton = document.getElementById('disconnectButton');
const connectionStatus = document.getElementById('connectionStatus');
const sourceVideo = document.getElementById('sourceVideo');
const resultFrameImage = document.getElementById('resultFrameImage');
const overlayCanvas = document.getElementById('overlayCanvas');
const captureCanvas = document.getElementById('captureCanvas');
const objectCount = document.getElementById('objectCount');
const objectsList = document.getElementById('objectsList');
const startButton = document.getElementById('startButton');
const stopButton = document.getElementById('stopButton');
const commandStatus = document.getElementById('commandStatus');
const captureFrameButton = document.getElementById('captureFrameButton');
const sendFrameButton = document.getElementById('sendFrameButton');
const debugLog = document.getElementById('debugLog');
const startCameraButton = document.getElementById('startCameraButton');
const stopCameraButton = document.getElementById('stopCameraButton');
const startStreamingButton = document.getElementById('startStreamingButton');
const stopStreamingButton = document.getElementById('stopStreamingButton');
const cameraSelect = document.getElementById('cameraSelect');
const cameraStatus = document.getElementById('cameraStatus');
const liveStatus = document.getElementById('liveStatus');
const captureStatus = document.getElementById('captureStatus');
const responseStatus = document.getElementById('responseStatus');
const modeSelect = document.getElementById('modeSelect');
const modeBadge = document.getElementById('modeBadge');
const processedModeLabel = document.getElementById('processedModeLabel');
const objectCountMirror = document.getElementById('objectCountMirror');
const resultFramePlaceholder = document.getElementById('resultFramePlaceholder');
const resultTitle = document.getElementById('resultTitle');
const resultDescription = document.getElementById('resultDescription');

let socket = null;
let cameraStream = null;
let lastCapturedFrame = '';
let isStreaming = false;
let isProcessingFrame = false;
let streamingIntervalId = null;
let lastFrameSentAt = 0;
let lastLiveMode = 'original';
let isManualFramePending = false;
let latestOverlayObjects = [];
let latestAnalysisWidth = 0;
let latestAnalysisHeight = 0;
let previousOverlayObject = null;
let availableCameras = [];
let selectedCameraId = '';

const STREAM_INTERVAL_MS = 900;
const OVERLAY_SMOOTHING_ALPHA = 0.7;
const LIVE_CAPTURE_WIDTH = 320;
const LIVE_CAPTURE_HEIGHT = 240;
const LIVE_CAPTURE_QUALITY = 0.55;

connectButton.addEventListener('click', connectToBackend);
disconnectButton.addEventListener('click', disconnectFromBackend);
startButton.addEventListener('click', () => sendCommand('start'));
stopButton.addEventListener('click', () => sendCommand('stop'));
startCameraButton.addEventListener('click', () => {
    void startCamera(cameraSelect.value || selectedCameraId);
});
stopCameraButton.addEventListener('click', stopCamera);
captureFrameButton.addEventListener('click', captureLocalFrame);
sendFrameButton.addEventListener('click', sendCapturedFrame);
startStreamingButton.addEventListener('click', startStreamingAnalysis);
stopStreamingButton.addEventListener('click', stopStreamingAnalysis);
cameraSelect.addEventListener('change', () => {
    selectedCameraId = cameraSelect.value;
    if (cameraStream) {
        void switchCamera(cameraSelect.value);
    } else {
        refreshControlState();
    }
});
sourceVideo.addEventListener('loadedmetadata', syncOverlayCanvasSize);
window.addEventListener('resize', syncOverlayCanvasSize);
if (navigator.mediaDevices && typeof navigator.mediaDevices.addEventListener === 'function') {
    navigator.mediaDevices.addEventListener('devicechange', () => {
        void handleDeviceChange();
    });
}

updateCameraState('Камера іске қосылмаған', 'status-disconnected');
updateConnectionState('Қосылмаған', 'status-disconnected');
updateLiveState('Тоқтатылған', 'status-disconnected');
updateModeBadge();
updateResultPresentation(modeSelect.value);
updateMainViewState();
refreshControlState();
void refreshCameraDevices();

modeSelect.addEventListener('change', () => {
    updateModeBadge();
    updateResultPresentation(modeSelect.value);
    if (getSocketReadyState() === WebSocket.OPEN) {
        setPipelineWaitingState('Таңдалған режим үшін келесі кадр күтілуде');
    }
});

function connectToBackend() {
    const currentState = getSocketReadyState();
    logDebug(`Қосылу сұралды. Ағымдағы readyState=${describeReadyState(currentState)}`);

    if (currentState === WebSocket.OPEN) {
        logDebug('Қосылым бұрыннан ашық');
        return;
    }

    if (currentState === WebSocket.CONNECTING) {
        logDebug('Қосылым әлі орнатылып жатыр');
        return;
    }

    const address = wsAddressInput.value.trim();
    if (!address) {
        updateConnectionState('Қате', 'status-error');
        commandStatus.textContent = 'WebSocket мекенжайын енгізіңіз';
        return;
    }

    updateConnectionState('Қосылуда', 'status-disconnected');
    logDebug(`WebSocket жасалуда: ${address}`);

    socket = new WebSocket(address);
    updateMainViewState('Backend-пен байланыс орнатылуда');
    refreshControlState();

    socket.onopen = () => {
        logDebug(`WebSocket ашылды. readyState=${describeReadyState(socket.readyState)}`);
        updateConnectionState('Қосылған', 'status-connected');
        commandStatus.textContent = 'Backend-пен байланыс орнатылды';
        setPipelineWaitingState(hasCapturedFrame()
            ? 'Live іске қосылмаған немесе кадр жіберілмеген'
            : 'Кадр әлі алынған жоқ');
        responseStatus.textContent = hasCapturedFrame()
                ? 'Кадр дайын, енді backend-ке жіберуге болады'
                : 'WebSocket қосылды. Енді жергілікті кадр түсіріңіз';
        refreshControlState();
    };

    socket.onmessage = (event) => {
        logDebug(`Хабарлама алынды: ${trimLogMessage(event.data, 240)}`);

        try {
            const data = JSON.parse(event.data);
            handleSocketMessage(data);
        } catch (error) {
            responseStatus.textContent = 'Серверден жарамсыз JSON келді';
            logDebug(`JSON parse қатесі: ${error.message}`);
        }
    };

    socket.onerror = (event) => {
        logDebug(`WebSocket error: ${event.type}, readyState=${describeReadyState(getSocketReadyState())}, liveMode=${lastLiveMode}, isStreaming=${isStreaming}`);
        updateConnectionState('Қате', 'status-error');
        commandStatus.textContent = 'WebSocket қатесі пайда болды';
        responseStatus.textContent = 'WebSocket қатесі пайда болды';
        isManualFramePending = false;
        isProcessingFrame = false;
        stopStreamingAnalysis('WebSocket қатесі пайда болды');
        updateMainViewState('Backend-пен байланыс жоқ');
        refreshControlState();
    };

    socket.onclose = (event) => {
        logDebug(`WebSocket жабылды. code=${event.code}, reason=${event.reason || 'жоқ'}, wasClean=${event.wasClean}, liveMode=${lastLiveMode}, isStreaming=${isStreaming}`);
        socket = null;
        isManualFramePending = false;
        isProcessingFrame = false;
        stopStreamingAnalysis('WebSocket жабық');
        updateConnectionState('Қосылмаған', 'status-disconnected');
        commandStatus.textContent = 'Байланыс үзілді';
        updateMainViewState('WebSocket қосылмаған');
        responseStatus.textContent = hasCapturedFrame()
                ? 'WebSocket жабық. Дайын кадр бар, қайта қосылуға болады'
                : 'WebSocket жабық';
        refreshControlState();
    };
}

function disconnectFromBackend() {
    logDebug(`Пайдаланушы WebSocket қосылымын жапты. readyState=${describeReadyState(getSocketReadyState())}`);

    if (socket) {
        socket.close();
    }

    isManualFramePending = false;
    isProcessingFrame = false;
    stopStreamingAnalysis('WebSocket ажыратылды');
    updateConnectionState('Қосылмаған', 'status-disconnected');
    commandStatus.textContent = 'Күту режимі';
    updateMainViewState('WebSocket қосылмаған');
    responseStatus.textContent = hasCapturedFrame()
            ? 'WebSocket ажыратылды. Кадр жергілікті түрде сақталған'
            : 'WebSocket ажыратылды';
    refreshControlState();
}

async function refreshCameraDevices(preferredDeviceId) {
    if (!navigator.mediaDevices || !navigator.mediaDevices.enumerateDevices) {
        cameraSelect.innerHTML = '<option value="">Камера API қолжетімсіз</option>';
        cameraSelect.disabled = true;
        return;
    }

    try {
        const devices = await navigator.mediaDevices.enumerateDevices();
        availableCameras = devices.filter((device) => device.kind === 'videoinput');

        if (!availableCameras.length) {
            selectedCameraId = '';
            cameraSelect.innerHTML = '<option value="">Камера табылмады</option>';
            cameraSelect.disabled = true;
            refreshControlState();
            return;
        }

        const desiredId = preferredDeviceId
            || selectedCameraId
            || getCurrentTrackDeviceId()
            || availableCameras[0].deviceId;

        const selectedExists = availableCameras.some((camera) => camera.deviceId === desiredId);
        selectedCameraId = selectedExists ? desiredId : availableCameras[0].deviceId;

        cameraSelect.innerHTML = availableCameras.map((camera, index) => {
            const label = camera.label?.trim() || `Камера ${index + 1}`;
            const selected = camera.deviceId === selectedCameraId ? ' selected' : '';
            return `<option value="${escapeHtml(camera.deviceId)}"${selected}>${escapeHtml(label)}</option>`;
        }).join('');

        cameraSelect.disabled = false;
        refreshControlState();
    } catch (error) {
        logDebug(`Камералар тізімін алу қатесі: ${error.message}`);
        cameraSelect.innerHTML = '<option value="">Камералар жүктелмеді</option>';
        cameraSelect.disabled = true;
    }
}

async function handleDeviceChange() {
    const previousDeviceId = selectedCameraId || getCurrentTrackDeviceId();
    await refreshCameraDevices(previousDeviceId);

    if (!cameraStream) {
        return;
    }

    const activeDeviceStillExists = availableCameras.some((camera) => camera.deviceId === previousDeviceId);
    if (activeDeviceStillExists) {
        return;
    }

    if (availableCameras.length) {
        logDebug(`Ағымдағы камера ажыратылды, автоматты ауысу: ${availableCameras[0].label || 'Камера 1'}`);
        captureStatus.textContent = 'Алдыңғы камера ажыратылды, басқа камераға ауыстырылуда';
        await switchCamera(availableCameras[0].deviceId, { reason: 'Камера ауыстырылды' });
        return;
    }

    captureStatus.textContent = 'Камера ажыратылды';
    stopCamera();
}

function getCurrentTrackDeviceId() {
    const track = cameraStream?.getVideoTracks?.()[0];
    const settings = track?.getSettings?.();
    return settings?.deviceId || '';
}

async function openCameraStream(deviceId) {
    const videoConstraints = deviceId
        ? { deviceId: { exact: deviceId } }
        : true;

    return navigator.mediaDevices.getUserMedia({
        video: videoConstraints,
        audio: false
    });
}

async function switchCamera(deviceId, options = {}) {
    if (!deviceId) {
        return;
    }

    if (cameraStream && getCurrentTrackDeviceId() === deviceId) {
        selectedCameraId = deviceId;
        cameraSelect.value = deviceId;
        return;
    }

    await startCamera(deviceId, {
        forceRestart: true,
        reason: options.reason || 'Камера ауыстырылды'
    });
}

async function startCamera(deviceId, options = {}) {
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
        const message = 'Бұл браузер камера API-ін қолдамайды';
        updateCameraState('Қате', 'status-error');
        captureStatus.textContent = message;
        logDebug(message);
        return;
    }

    if (!window.isSecureContext && location.hostname !== 'localhost' && location.hostname !== '127.0.0.1') {
        const message = 'Камера тек localhost немесе HTTPS ішінде ашылады';
        updateCameraState('Қате', 'status-error');
        captureStatus.textContent = message;
        logDebug(message);
        return;
    }

    const requestedDeviceId = deviceId || cameraSelect.value || selectedCameraId || '';
    const currentDeviceId = getCurrentTrackDeviceId();
    const forceRestart = Boolean(options.forceRestart);

    if (cameraStream && !forceRestart) {
        logDebug('Камера бұрыннан іске қосылған');
        return;
    }

    if (cameraStream && forceRestart && currentDeviceId === requestedDeviceId) {
        logDebug('Таңдалған камера қазірдің өзінде белсенді');
        return;
    }

    const previousStream = cameraStream;

    try {
        logDebug(requestedDeviceId
            ? `Камера іске қосылуда. deviceId=${requestedDeviceId}`
            : 'Камераға рұқсат сұралуда');
        const stream = await openCameraStream(requestedDeviceId);

        if (previousStream) {
            previousStream.getTracks().forEach((track) => track.stop());
        }

        cameraStream = stream;
        sourceVideo.srcObject = stream;
        sourceVideo.muted = true;
        sourceVideo.playsInline = true;
        await sourceVideo.play();

        selectedCameraId = getCurrentTrackDeviceId() || requestedDeviceId || selectedCameraId;
        await refreshCameraDevices(selectedCameraId);

        captureStatus.textContent = 'Кадр әлі түсірілген жоқ';
        updateCameraState('Камера қосылған', 'status-connected');
        syncOverlayCanvasSize();
        updateMainViewState();
        if (options.reason) {
            responseStatus.textContent = options.reason;
        }
        logDebug(`Камера іске қосылды. deviceId=${selectedCameraId || 'default'}, width=${sourceVideo.videoWidth || 0}, height=${sourceVideo.videoHeight || 0}`);
        refreshControlState();
    } catch (error) {
        if (previousStream && !cameraStream) {
            cameraStream = previousStream;
        }
        const message = mapCameraError(error);
        updateCameraState('Қате', 'status-error');
        captureStatus.textContent = message;
        logDebug(`Камера қатесі: ${message}`);
        await refreshCameraDevices(selectedCameraId || currentDeviceId);
        refreshControlState();
    }
}

function stopCamera() {
    if (!cameraStream) {
        updateCameraState('Камера іске қосылмаған', 'status-disconnected');
        void refreshCameraDevices(selectedCameraId);
        refreshControlState();
        return;
    }

    cameraStream.getTracks().forEach((track) => track.stop());
    cameraStream = null;
    sourceVideo.pause();
    sourceVideo.srcObject = null;
    captureCanvas.style.display = 'none';
    lastCapturedFrame = '';
    isManualFramePending = false;
    isProcessingFrame = false;
    previousOverlayObject = null;
    clearOverlay();
    stopStreamingAnalysis('Камера тоқтатылды');
    updateCameraState('Камера іске қосылмаған', 'status-disconnected');
    updateMainViewState('Камераны іске қосыңыз');
    captureStatus.textContent = 'Камера тоқтатылды';
    responseStatus.textContent = getSocketReadyState() === WebSocket.OPEN
            ? 'WebSocket қосылған. Жаңа кадр түсіріңіз'
            : 'Алдымен WebSocket-ке қосылыңыз және кадр түсіріңіз';
    logDebug('Камера тоқтатылды');
    void refreshCameraDevices(selectedCameraId);
    refreshControlState();
}

function captureLocalFrame() {
    const frameDataUrl = captureFrameToCanvas();
    if (!frameDataUrl) {
        return;
    }

    lastCapturedFrame = frameDataUrl.split(',')[1];
    captureStatus.textContent = `Жергілікті кадр сәтті түсірілді. JPEG ұзындығы: ${lastCapturedFrame.length}`;
    responseStatus.textContent = getSocketReadyState() === WebSocket.OPEN
            ? 'Кадр дайын. Енді backend-ке жіберуге болады'
            : 'Кадр дайын. Енді WebSocket-ке қосылыңыз';
    logDebug(`Жергілікті кадр түсірілді. base64Length=${lastCapturedFrame.length}`);
    refreshControlState();
}

function sendCapturedFrame() {
    sendFrameToBackend(false);
}

function sendFrameToBackend(useLiveCapture) {
    const readyState = getSocketReadyState();
    logDebug(`Кадрды backend-ке жіберу сұралды. readyState=${describeReadyState(readyState)}, live=${useLiveCapture}, mode=${modeSelect.value}`);

    if (useLiveCapture && !cameraStream) {
        responseStatus.textContent = 'Ағынды талдау үшін камера қосулы болуы керек';
        refreshControlState();
        return;
    }

    if (!useLiveCapture && !hasCapturedFrame()) {
        responseStatus.textContent = 'Алдымен кадр түсіріңіз';
        setPipelineWaitingState('Кадр әлі алынған жоқ');
        refreshControlState();
        return;
    }

    if (readyState !== WebSocket.OPEN) {
        responseStatus.textContent = 'Алдымен WebSocket-ке қосылыңыз';
        updateMainViewState('WebSocket қосылмаған');
        refreshControlState();
        return;
    }

    if (!useLiveCapture && isManualFramePending) {
        if (!useLiveCapture) {
            responseStatus.textContent = 'Алдыңғы кадрдың жауабы әлі келген жоқ';
        }
        logDebug('Кадр жіберілмеді: алдыңғы сұраныс әлі аяқталмаған');
        return;
    }

    if (useLiveCapture && isProcessingFrame) {
        logDebug('Live кадр жіберілмеді: backend алдыңғы кадрды әлі өңдеп жатыр');
        return;
    }

    let image = lastCapturedFrame;
    if (useLiveCapture) {
        const frameDataUrl = captureFrameToCanvas(LIVE_CAPTURE_WIDTH, LIVE_CAPTURE_HEIGHT, LIVE_CAPTURE_QUALITY);
        if (!frameDataUrl) {
            responseStatus.textContent = 'Кадрды автоматты түсіру мүмкін болмады';
            setPipelineWaitingState('Камерадан кадр алу мүмкін болмады');
            refreshControlState();
            return;
        }
        image = frameDataUrl.split(',')[1];
        lastCapturedFrame = image;
        captureStatus.textContent = `Жергілікті кадр сәтті түсірілді. JPEG ұзындығы: ${lastCapturedFrame.length}`;
    }

    const payload = {
        type: 'frame',
        image,
        mode: modeSelect.value,
        stream: useLiveCapture ? 'live' : 'manual',
        responseProfile: useLiveCapture ? 'overlay' : 'full'
    };

    if (useLiveCapture) {
        lastLiveMode = payload.mode;
        isProcessingFrame = true;
    } else {
        isManualFramePending = true;
    }
    lastFrameSentAt = Date.now();
    responseStatus.textContent = useLiveCapture
            ? `Бейне кадры backend-ке жіберілді. mode=${payload.mode}`
            : `Кадр backend-ке жіберілді. mode=${payload.mode}`;
    logDebug(`Кадр жіберілді. mode=${payload.mode}, profile=${payload.responseProfile}, base64Length=${payload.image.length}`);
    socket.send(JSON.stringify(payload));
    refreshControlState();
}

function startStreamingAnalysis() {
    if (isStreaming) {
        logDebug('Бейне талдауы бұрыннан іске қосылған');
        return;
    }

    if (streamingIntervalId) {
        logDebug('Live таймері бұрыннан бар, жаңа цикл ашылмады');
        return;
    }

    if (!cameraStream) {
        responseStatus.textContent = 'Алдымен камераны іске қосыңыз';
        refreshControlState();
        return;
    }

    if (getSocketReadyState() !== WebSocket.OPEN) {
        stopStreamingAnalysis('WebSocket жабық');
        responseStatus.textContent = 'Алдымен WebSocket-ке қосылыңыз';
        refreshControlState();
        return;
    }

    if (sourceVideo.readyState < HTMLMediaElement.HAVE_CURRENT_DATA || !sourceVideo.videoWidth || !sourceVideo.videoHeight) {
        responseStatus.textContent = 'Live бастау үшін камерадан валидті кадр алу керек';
        refreshControlState();
        return;
    }

    isStreaming = true;
    lastLiveMode = modeSelect.value || 'original';
    latestOverlayObjects = [];
    previousOverlayObject = null;
    isProcessingFrame = false;
    updateLiveState('Қосылған', 'status-connected');
    responseStatus.textContent = `Бейне талдауы басталды. Интервал: ${STREAM_INTERVAL_MS} мс`;
    logDebug(`Бейне талдауы басталды. interval=${STREAM_INTERVAL_MS}ms, mode=${lastLiveMode}`);

    if (streamingIntervalId) {
        clearInterval(streamingIntervalId);
    }

    streamingIntervalId = window.setInterval(() => {
        if (!isStreaming) {
            return;
        }
        if (getSocketReadyState() !== WebSocket.OPEN || !cameraStream) {
            stopStreamingAnalysis('Live талдау тоқтатылды: байланыс немесе камера жоқ');
            return;
        }
        if (Date.now() - lastFrameSentAt < STREAM_INTERVAL_MS) {
            return;
        }
        sendFrameToBackend(true);
    }, STREAM_INTERVAL_MS);

    refreshControlState();
}

function stopStreamingAnalysis(reason) {
    if (streamingIntervalId) {
        clearInterval(streamingIntervalId);
        streamingIntervalId = null;
    }

    const wasStreaming = isStreaming;
    isStreaming = false;
    isProcessingFrame = false;
    previousOverlayObject = null;
    updateLiveState('Тоқтатылған', 'status-disconnected');
    clearOverlay();

    if (wasStreaming) {
        const message = reason || 'Бейне талдауы тоқтатылды';
        responseStatus.textContent = message;
        logDebug(message);
    }

    refreshControlState();
}

function captureFrameToCanvas(targetWidth, targetHeight, jpegQuality) {
    if (!cameraStream) {
        captureStatus.textContent = 'Алдымен камераны іске қосыңыз';
        logDebug('Кадр түсірілмеді: камера іске қосылмаған');
        return '';
    }

    if (sourceVideo.readyState < HTMLMediaElement.HAVE_CURRENT_DATA || !sourceVideo.videoWidth || !sourceVideo.videoHeight) {
        captureStatus.textContent = 'Бейне ағыны әлі дайын емес';
        logDebug('Кадр түсірілмеді: video элементі дайын емес');
        return '';
    }

    const sourceWidth = sourceVideo.videoWidth;
    const sourceHeight = sourceVideo.videoHeight;
    const width = targetWidth || sourceWidth;
    const height = targetHeight || sourceHeight;
    const context = captureCanvas.getContext('2d');

    captureCanvas.width = width;
    captureCanvas.height = height;
    context.clearRect(0, 0, width, height);
    context.drawImage(sourceVideo, 0, 0, sourceWidth, sourceHeight, 0, 0, width, height);

    const quality = typeof jpegQuality === 'number' ? jpegQuality : 0.8;
    const imageDataUrl = captureCanvas.toDataURL('image/jpeg', quality);
    if (!imageDataUrl || imageDataUrl === 'data:,') {
        captureStatus.textContent = 'Кадрды түсіру мүмкін болмады';
        logDebug('Canvas бос кадр қайтарды');
        return '';
    }

    captureCanvas.style.display = 'block';
    return imageDataUrl;
}

function handleSocketMessage(data) {
    if (data.status === 'error') {
        isManualFramePending = false;
        isProcessingFrame = false;
        responseStatus.textContent = data.message || 'Backend қате қайтарды';
        logDebug(`Backend қатесі: ${data.message || 'белгісіз'}`);
        setPipelineWaitingState(data.message || 'Backend қате қайтарды');
        refreshControlState();
        return;
    }

    if (data.messageType === 'command') {
        commandStatus.textContent = data.message || 'Команда өңделді';
        return;
    }

    if (data.messageType === 'frame') {
        if ((data.responseProfile || '') === 'overlay') {
            isProcessingFrame = false;
        } else {
            isManualFramePending = false;
        }
        const responseProfile = data.responseProfile || 'full';
        const responseImageLength = (data.processedImage || '').length;
        latestOverlayObjects = smoothOverlayObjects(Array.isArray(data.objects) ? data.objects : []);
        latestAnalysisWidth = Number(data.analysisWidth || 0);
        latestAnalysisHeight = Number(data.analysisHeight || 0);
        updateDisplayedResult(data);
        drawOverlay();

        objectCount.textContent = String(data.objectCount ?? 0);
        objectCountMirror.textContent = String(data.objectCount ?? 0);
        processedModeLabel.textContent = `mode=${data.renderedVariant || data.mode || 'original'}`;
        renderObjects(latestOverlayObjects);

        responseStatus.textContent = `Backend кадрды қайтарды. mode=${data.mode || 'original'}, variant=${data.renderedVariant || 'none'}, profile=${responseProfile}`;
        logDebug(`Backend кадрды қайтарды. mode=${data.mode || 'original'}, variant=${data.renderedVariant || 'none'}, profile=${responseProfile}, responseImageLength=${responseImageLength}`);
        refreshControlState();
    }
}

function renderObjects(objects) {
    if (!objects.length) {
        objectsList.innerHTML = '<div class="empty-state">Нысандар табылған жоқ</div>';
        return;
    }

    objectsList.innerHTML = objects.map((object, index) => `
        <div class="object-card">
            <strong>Нысан ${index + 1}</strong>
            <div class="object-item">
                <span>X координаты</span>
                <strong>${object.x}</strong>
            </div>
            <div class="object-item">
                <span>Y координаты</span>
                <strong>${object.y}</strong>
            </div>
            <div class="object-item">
                <span>Ені</span>
                <strong>${object.width}</strong>
            </div>
            <div class="object-item">
                <span>Биіктігі</span>
                <strong>${object.height}</strong>
            </div>
        </div>
    `).join('');
}

function sendCommand(command) {
    const readyState = getSocketReadyState();
    logDebug(`Команда жіберу сұралды: ${command}. readyState=${describeReadyState(readyState)}`);

    if (readyState !== WebSocket.OPEN) {
        commandStatus.textContent = 'Алдымен backend-ке қосылыңыз';
        refreshControlState();
        return;
    }

    socket.send(JSON.stringify({
        type: 'command',
        command
    }));
    logDebug(`Команда жіберілді: ${command}`);
}

function refreshControlState() {
    const readyState = getSocketReadyState();
    const socketOpen = readyState === WebSocket.OPEN;
    const socketConnecting = readyState === WebSocket.CONNECTING;
    const cameraActive = Boolean(cameraStream);
    const frameReady = hasCapturedFrame();

    connectButton.disabled = socketOpen || socketConnecting;
    disconnectButton.disabled = !socket && !socketConnecting;
    startButton.disabled = !socketOpen;
    stopButton.disabled = !socketOpen;
    cameraSelect.disabled = !availableCameras.length;
    startCameraButton.disabled = cameraActive;
    stopCameraButton.disabled = !cameraActive;
    captureFrameButton.disabled = !cameraActive || isStreaming;
    sendFrameButton.disabled = !frameReady || !socketOpen || isManualFramePending || isStreaming;
    startStreamingButton.disabled = !cameraActive || !socketOpen || isStreaming;
    stopStreamingButton.disabled = !isStreaming;
}

function hasCapturedFrame() {
    return Boolean(lastCapturedFrame);
}

function updateConnectionState(label, className) {
    connectionStatus.textContent = label;
    connectionStatus.className = className;
}

function updateCameraState(label, className) {
    cameraStatus.textContent = label;
    cameraStatus.className = className;
}

function updateLiveState(label, className) {
    liveStatus.textContent = label;
    liveStatus.className = className;
}

function updatePipelineImage(placeholderElement, showVideo, emptyMessage) {
    if (!placeholderElement) {
        return;
    }

    if (showVideo) {
        placeholderElement.style.display = 'none';
        return;
    }

    placeholderElement.textContent = emptyMessage;
    placeholderElement.style.display = 'flex';
}

function resetPipelineState(message) {
    updatePipelineImage(resultFramePlaceholder, Boolean(cameraStream), message);
    clearOverlay();
    objectCount.textContent = '0';
    objectCountMirror.textContent = '0';
    objectsList.innerHTML = '<div class="empty-state">Нысандар табылған жоқ</div>';
}

function setPipelineWaitingState(message) {
    updateMainViewState(message);
    clearOverlay();
    objectCount.textContent = '0';
    objectCountMirror.textContent = '0';
    objectsList.innerHTML = '<div class="empty-state">Нысандар табылған жоқ</div>';
}

function updateDisplayedResult(data) {
    const selectedMode = modeSelect.value || 'original';
    const renderedVariant = data.renderedVariant || '';

    if (selectedMode === 'mask') {
        showBackendImage(data.maskImage, 'mask', renderedVariant, 'Маска әлі алынған жоқ');
        return;
    }

    if (selectedMode === 'mask_boxes') {
        showBackendImage(data.maskWithBoxesImage, 'maskWithBoxes', renderedVariant, 'Маска + анықтау әлі алынған жоқ');
        return;
    }

    if (selectedMode === 'detection') {
        showLiveVideo();
        return;
    }

    showLiveVideo();
}

function updateMainViewState(backendMessage) {
    const selectedMode = modeSelect.value || 'original';
    if (cameraStream) {
        if (selectedMode === 'mask' || selectedMode === 'mask_boxes') {
            resultFrameImage.removeAttribute('src');
            resultFrameImage.style.display = 'none';
            sourceVideo.style.display = 'none';
            overlayCanvas.style.display = 'none';
            updatePipelineImage(resultFramePlaceholder, false, backendMessage || 'Backend нәтижесі күтілуде');
            return;
        }
        showLiveVideo();
        return;
    }

    if (backendMessage) {
        updatePipelineImage(resultFramePlaceholder, false, backendMessage);
        return;
    }

    updatePipelineImage(resultFramePlaceholder, false, 'Камераны іске қосыңыз');
}

function updateResultPresentation(mode) {
    const presentation = getModePresentation(mode);
    resultTitle.textContent = presentation.title;
    resultDescription.textContent = presentation.description;
    processedModeLabel.textContent = `mode=${presentation.badge}`;
    drawOverlay();
}

function getModePresentation(mode) {
    if (mode === 'mask') {
        return {
            title: 'Маска',
            description: 'Камера видеосы көрсетіледі, backend маска режимінде талдау жасайды',
            badge: 'mask'
        };
    }
    if (mode === 'mask_boxes') {
        return {
            title: 'Маска + анықтау',
            description: 'Камера видеосы үстіне bounding box overlay салынады',
            badge: 'mask_boxes'
        };
    }
    if (mode === 'detection') {
        return {
            title: 'Анықтау',
            description: 'Камера видеосы үстіне анықталған нысан overlay ретінде көрсетіледі',
            badge: 'detection'
        };
    }

    return {
        title: 'Бастапқы кадр',
        description: 'Камерадан тікелей бейне backend кідірісінсіз көрсетіледі',
        badge: 'original'
    };
}

function shouldShowOverlay() {
    const mode = modeSelect.value || 'original';
    return mode === 'detection' || mode === 'mask_boxes';
}

function smoothOverlayObjects(objects) {
    if (!objects.length) {
        previousOverlayObject = null;
        return [];
    }

    if (objects.length > 1) {
        previousOverlayObject = null;
        return objects.map((object) => ({ ...object }));
    }

    const current = objects[0];
    if (!previousOverlayObject) {
        previousOverlayObject = { ...current };
        return [{ ...current }];
    }

    const smoothed = {
        x: smoothCoordinate(previousOverlayObject.x, current.x),
        y: smoothCoordinate(previousOverlayObject.y, current.y),
        width: smoothCoordinate(previousOverlayObject.width, current.width),
        height: smoothCoordinate(previousOverlayObject.height, current.height)
    };

    previousOverlayObject = { ...smoothed };
    return [smoothed];
}

function smoothCoordinate(previousValue, currentValue) {
    return Math.round(
        (OVERLAY_SMOOTHING_ALPHA * previousValue)
        + ((1 - OVERLAY_SMOOTHING_ALPHA) * currentValue)
    );
}

function syncOverlayCanvasSize() {
    if (!overlayCanvas) {
        return;
    }

    const width = sourceVideo.videoWidth || sourceVideo.clientWidth || 640;
    const height = sourceVideo.videoHeight || sourceVideo.clientHeight || 420;
    overlayCanvas.width = width;
    overlayCanvas.height = height;
}

function clearOverlay() {
    if (!overlayCanvas) {
        return;
    }
    syncOverlayCanvasSize();
    const context = overlayCanvas.getContext('2d');
    context.clearRect(0, 0, overlayCanvas.width, overlayCanvas.height);
}

function drawOverlay() {
    if (!overlayCanvas) {
        return;
    }

    syncOverlayCanvasSize();
    const context = overlayCanvas.getContext('2d');
    context.clearRect(0, 0, overlayCanvas.width, overlayCanvas.height);

    if (!shouldShowOverlay() || !latestOverlayObjects.length || !latestAnalysisWidth || !latestAnalysisHeight) {
        return;
    }

    const scaleX = overlayCanvas.width / latestAnalysisWidth;
    const scaleY = overlayCanvas.height / latestAnalysisHeight;

    context.strokeStyle = '#36c275';
    context.lineWidth = 3;
    context.fillStyle = 'rgba(54, 194, 117, 0.15)';

    latestOverlayObjects.forEach((object) => {
        const x = object.x * scaleX;
        const y = object.y * scaleY;
        const width = object.width * scaleX;
        const height = object.height * scaleY;

        context.fillRect(x, y, width, height);
        context.strokeRect(x, y, width, height);
    });
}

function showLiveVideo() {
    sourceVideo.style.display = 'block';
    overlayCanvas.style.display = 'block';
    resultFrameImage.style.display = 'none';
    updatePipelineImage(resultFramePlaceholder, Boolean(cameraStream), 'Камерадан тікелей бейне қолжетімсіз');
}

function showBackendImage(base64Image, expectedVariant, renderedVariant, emptyMessage) {
    if (!base64Image) {
        resultFrameImage.removeAttribute('src');
        resultFrameImage.style.display = 'none';
        sourceVideo.style.display = 'none';
        overlayCanvas.style.display = 'none';
        updatePipelineImage(resultFramePlaceholder, false, emptyMessage);
        logDebug(`Variant preview missing. expected=${expectedVariant}, renderedVariant=${renderedVariant || 'none'}`);
        return;
    }

    resultFrameImage.src = `data:image/jpeg;base64,${base64Image}`;
    resultFrameImage.style.display = 'block';
    sourceVideo.style.display = 'none';
    overlayCanvas.style.display = 'none';
    updatePipelineImage(resultFramePlaceholder, true, '');
    logDebug(`Variant preview shown. expected=${expectedVariant}, renderedVariant=${renderedVariant || 'none'}`);
}

function updateModeBadge() {
    const currentMode = modeSelect.value || 'original';
    modeBadge.textContent = `mode=${currentMode}`;
}

function getSocketReadyState() {
    return socket ? socket.readyState : WebSocket.CLOSED;
}

function escapeHtml(value) {
    return String(value)
        .replaceAll('&', '&amp;')
        .replaceAll('<', '&lt;')
        .replaceAll('>', '&gt;')
        .replaceAll('"', '&quot;')
        .replaceAll("'", '&#39;');
}

function describeReadyState(readyState) {
    if (readyState === WebSocket.CONNECTING) {
        return 'CONNECTING';
    }
    if (readyState === WebSocket.OPEN) {
        return 'OPEN';
    }
    if (readyState === WebSocket.CLOSING) {
        return 'CLOSING';
    }
    return 'CLOSED';
}

function mapCameraError(error) {
    if (!error || !error.name) {
        return 'Камераны іске қосу мүмкін болмады';
    }

    if (error.name === 'NotAllowedError') {
        return 'Браузер камераға рұқсат бермеді';
    }

    if (error.name === 'NotFoundError' || error.name === 'DevicesNotFoundError') {
        return 'Камера құрылғысы табылмады';
    }

    if (error.name === 'NotReadableError' || error.name === 'TrackStartError') {
        return 'Камераны басқа қосымша пайдаланып тұр';
    }

    if (error.name === 'OverconstrainedError' || error.name === 'ConstraintNotSatisfiedError') {
        return 'Камера параметрлері қолданылмады';
    }

    if (error.name === 'AbortError') {
        return 'Камераны іске қосу тоқтатылды';
    }

    if (error.name === 'SecurityError') {
        return 'Қауіпсіздік шектеуі камераны бұғаттады';
    }

    return `Камера қатесі: ${error.name}`;
}

function logDebug(message) {
    const timestamp = new Date().toLocaleTimeString('kk-KZ', { hour12: false });
    const line = `[${timestamp}] ${message}`;
    console.log(line);
    debugLog.textContent = `${line}\n${debugLog.textContent}`.trim();
}

function trimLogMessage(message, maxLength) {
    if (!message || message.length <= maxLength) {
        return message;
    }
    return `${message.slice(0, maxLength)}...`;
}
