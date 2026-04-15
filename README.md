# MVP веб-жүйе: автономды мобильді роботты басқару

Бұл жоба дипломдық жұмысқа арналған минималды веб-жүйе болып табылады. Жүйе камера кадрларын браузерден Java backend-ке WebSocket арқылы жібереді, backend OpenCV көмегімен кадрды өңдейді және нәтижені қайтадан веб-интерфейске қайтарады.

## Жоба құрылымы

```text
project/
  backend/
    src/main/java/kz/diploma/robot/
      model/
      server/
      service/
    build.gradle
    settings.gradle
  frontend/
    index.html
    style.css
    script.js
  README.md
```

## Не іске асырылды

- Java backend
- WebSocket сервері
- OpenCV арқылы кадр өңдеу
- HSV filtering
- binary mask
- contour detection
- bounding rectangle арқылы нысандарды табу
- бір беттік frontend панелі
- `start` және `stop` командаларын қабылдайтын backend-заглушка

## Технологиялар

### Backend

- Java 17
- Gradle
- Java-WebSocket
- Jackson
- OpenCV (`nu.pattern:opencv`)

### Frontend

- HTML
- CSS
- JavaScript

## Жұмыс логикасы

1. Браузерде панель ашылады.
2. Пайдаланушы WebSocket адресін енгізеді.
3. `Қосылу` батырмасы басылғаннан кейін frontend камераны ашады.
4. Frontend әр 500 мс сайын кадрды JPEG base64 ретінде backend-ке жібереді.
5. Backend кадрды OpenCV арқылы өңдейді.
6. Backend өңделген суретті және табылған нысандар тізімін JSON ретінде қайтарады.
7. Frontend өңделген кадрды, нысандар санын және координаттарын көрсетеді.
8. `Бастау` және `Тоқтату` батырмалары backend-ке команда жібереді.

## Қолданылатын хабарламалар форматы

### Frontend → Backend

Кадр:

```json
{
  "type": "frame",
  "image": "base64_string_here",
  "mode": "detection"
}
```

Команда:

```json
{
  "type": "command",
  "command": "start"
}
```

### Backend → Frontend

```json
{
  "status": "connected",
  "mode": "detection",
  "processedImage": "base64_string_here",
  "objects": [
    {
      "x": 100,
      "y": 120,
      "width": 50,
      "height": 40
    }
  ],
  "objectCount": 1,
  "message": "Кадр өңделді"
}
```

## Іске қосу нұсқаулығы

### 1. Қажетті ортаны орнату

Орнатылуы керек:

- Java 17
- Gradle

Ескерту: OpenCV native кітапханасы `nu.pattern:opencv` тәуелділігі арқылы автоматты түрде жүктеледі.

### 2. Backend іске қосу

Терминалда:

```bash
cd backend
gradle run
```

Егер жүйеде `gradle` жоқ болса, Gradle Wrapper қосуға да болады, бірақ бұл MVP үшін міндетті емес.

### 3. Frontend ашу

Backend іске қосылғаннан кейін браузерде мына мекенжайды ашыңыз:

```text
http://localhost:8080
```

WebSocket сервері мына портта жұмыс істейді:

```text
ws://localhost:8081
```

## Режимдер

- `Бастапқы кадр` - камерадан келген түпнұсқа сурет
- `Маска` - HSV фильтрациясынан кейінгі бинарлы маска
- `Анықтау режимі` - бастапқы сурет және bounding box

## HSV өңдеудің қарапайым параметрлері

MVP нұсқасында жасыл түске жақын аймақтарды бөлу үшін тұрақты диапазон қолданылды:

- lower HSV: `(35, 70, 70)`
- upper HSV: `(85, 255, 255)`

Бұл шешім әдейі қарапайым таңдалды, себебі жоба мақсаты - күрделі AI емес, OpenCV негізіндегі демонстрациялық MVP көрсету.

## Backend архитектурасы

- `RobotControlApplication` - қосымшаны іске қосу
- `StaticFileServer` - frontend файлдарын беру
- `RobotWebSocketServer` - WebSocket хабарламаларын қабылдау
- `FrameProcessingService` - кадрды өңдеу логикасы
- `CommandService` - `start` және `stop` командаларын өңдеу

## Қарапайымдық туралы

Бұл жобада әдейі келесі нәрселер қосылған жоқ:

- WebRTC
- база деректері
- авторизация
- localStorage
- auto reconnect
- YOLO және нейрондық желілер
- multi-camera
- күрделі роботтық интеграция

Егер нақты робот әлі қосылмаған болса, backend `start` және `stop` командаларын консольге шығарады және frontend-ке қабылданғанын хабарлайды.
