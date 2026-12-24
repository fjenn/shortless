import AVFoundation
import os
import Shared
import UIKit

/// What the camera shows, filling its frame and cut to fit.
final class CameraPreview: UIView {
    override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
    var previewLayer: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
}

/// The phone's camera (IosCamera in IosOs.kt): every lens of the back camera as one zoom, from
/// the ultra wide (0.5×) up; photos and videos with sound.
final class Camera: NSObject, IosCamera, AVCapturePhotoCaptureDelegate, AVCaptureFileOutputRecordingDelegate {
    private let session = AVCaptureSession()
    private let preview = CameraPreview()
    private let photos = AVCapturePhotoOutput()
    private let movies = AVCaptureMovieFileOutput()
    private let queue = DispatchQueue(label: "camera")
    private var device: AVCaptureDevice?
    private var input: AVCaptureDeviceInput?
    private var microphone: AVCaptureDeviceInput?
    private var events: (any IosCameraEvents)?
    private var front = false
    private var ready = false
    private var failed = false
    /// The device zoom at which the main lens takes over: zoom 1 as people know it.
    private var base: CGFloat = 1
    private var photoDone: (any IosMediaDone)?
    private var videoDone: (any IosMediaDone)?
    private var began: Date?
    private var observers: [NSObjectProtocol] = []
    private lazy var shown = preview.previewLayer
    private var coordinator: AVCaptureDevice.RotationCoordinator?

    var view: UIView { preview }

    override init() {
        super.init()
        _ = shown
        preview.backgroundColor = .black
        preview.previewLayer.session = session
        preview.previewLayer.videoGravity = .resizeAspectFill
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: AVCaptureSession.didStartRunningNotification, object: session, queue: .main) { [weak self] _ in
            self?.ready = true
            self?.report()
        })
        observers.append(center.addObserver(forName: AVCaptureSession.runtimeErrorNotification, object: session, queue: .main) { [weak self] _ in
            self?.queue.async { self?.session.startRunning() }
        })
    }

    deinit { observers.forEach(NotificationCenter.default.removeObserver) }

    func start(front: Bool, events: any IosCameraEvents) {
        self.events = events
        self.front = front
        queue.async { [self] in
            session.beginConfiguration()
            session.sessionPreset = .high
            if session.canAddOutput(photos) { session.addOutput(photos) }
            if session.canAddOutput(movies) { session.addOutput(movies) }
            movies.maxRecordedDuration = CMTime(seconds: 60.5, preferredTimescale: 600)
            useCamera()
            session.commitConfiguration()
            session.startRunning()
            DispatchQueue.main.async { self.report() }
        }
    }

    /// The back camera as one device across its lenses where the phone has them.
    private func pick(front: Bool) -> AVCaptureDevice? {
        if front {
            return AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .front)
        }
        for type in [AVCaptureDevice.DeviceType.builtInTripleCamera, .builtInDualWideCamera, .builtInDualCamera, .builtInWideAngleCamera] {
            if let device = AVCaptureDevice.default(type, for: .video, position: .back) { return device }
        }
        return nil
    }

    /// On the camera queue, inside a configuration.
    private func useCamera() {
        if let input { session.removeInput(input) }
        input = nil
        guard let device = pick(front: front), let input = try? AVCaptureDeviceInput(device: device), session.canAddInput(input) else {
            failed = true
            return
        }
        session.addInput(input)
        self.input = input
        self.device = device
        failed = false
        // Zoom 1 is the main lens: on a phone with an ultra wide, that is the first lens switch.
        let wide = device.constituentDevices.contains { $0.deviceType == .builtInUltraWideCamera }
        base = wide ? CGFloat(truncating: device.virtualDeviceSwitchOverVideoZoomFactors.first ?? 2) : 1
        try? device.lockForConfiguration()
        device.videoZoomFactor = base
        if device.isFocusModeSupported(.continuousAutoFocus) { device.focusMode = .continuousAutoFocus }
        device.unlockForConfiguration()
        photos.maxPhotoDimensions = device.activeFormat.supportedMaxPhotoDimensions.last ?? photos.maxPhotoDimensions
        coordinator = AVCaptureDevice.RotationCoordinator(device: device, previewLayer: shown)
        if let connection = movies.connection(with: .video),
           movies.availableVideoCodecTypes.contains(.h264) {
            var settings: [String: Any] = [AVVideoCodecKey: AVVideoCodecType.h264]
            if movies.supportedOutputSettingsKeys(for: connection).contains(AVVideoCompressionPropertiesKey) {
                settings[AVVideoCompressionPropertiesKey] = [AVVideoAverageBitRateKey: 4_000_000]
            }
            movies.setOutputSettings(settings, for: connection)
        }
    }

    /// How far this camera's picture has to be turned to stand upright on this portrait-only
    /// screen. It differs per camera: 90 for most, 0 for the square front camera of iPhone 17 on.
    /// Read on the main thread, with the preview on screen.
    private func uprightAngle() -> CGFloat {
        #if compiler(>=6.4)
        if #available(iOS 27.0, *), let coordinator {
            return coordinator.videoRotationAngleRelative(toDeviceOrientation: .portrait)
        }
        #endif
        if let coordinator, preview.window != nil { return coordinator.videoRotationAngleForHorizonLevelPreview }
        return 90
    }

    /// Upright and, on the front camera, mirrored like the preview. Set before every shot:
    /// switching cameras or adding the microphone makes new connections.
    private func orient(_ output: AVCaptureOutput, _ angle: CGFloat) {
        guard let connection = output.connection(with: .video) else { return }
        if connection.isVideoRotationAngleSupported(angle) { connection.videoRotationAngle = angle }
        if connection.isVideoMirroringSupported {
            connection.automaticallyAdjustsVideoMirroring = false
            connection.isVideoMirrored = front
        }
        let size = device.map { CMVideoFormatDescriptionGetDimensions($0.activeFormat.formatDescription) }
        Logger(subsystem: "tech.opena.sanscroll", category: "camera")
            .notice("shot front=\(self.front) angle=\(angle) format=\(size?.width ?? 0)x\(size?.height ?? 0)")
    }

    private func report() {
        guard let events else { return }
        let device = self.device
        let zoom = Double((device?.videoZoomFactor ?? 1) / base)
        let minZoom = Double((device?.minAvailableVideoZoomFactor ?? 1) / base)
        let maxZoom = Double(min(device?.maxAvailableVideoZoomFactor ?? 1, base * 10) / base)
        var stops: [Double] = []
        if let device, !front {
            if minZoom < 0.95 { stops.append(minZoom) }
            stops.append(1)
            for factor in device.virtualDeviceSwitchOverVideoZoomFactors.dropFirst(base > 1 ? 1 : 0) {
                let stop = Double(CGFloat(truncating: factor) / base)
                if stop > 1.05 && stop <= maxZoom { stops.append(stop) }
            }
            if stops.count == 1 && maxZoom >= 2 { stops.append(2) }
        }
        events.changed(
            front: front, ready: ready, failed: failed, zoom: zoom, minZoom: minZoom, maxZoom: maxZoom,
            stops: stops.map { KotlinDouble(value: $0) }, hasFlash: device?.hasFlash ?? false
        )
    }

    func flip() {
        if movies.isRecording { return }
        front.toggle()
        ready = false
        report()
        queue.async { [self] in
            session.beginConfiguration()
            useCamera()
            session.commitConfiguration()
            DispatchQueue.main.async {
                self.ready = self.session.isRunning
                self.report()
            }
        }
    }

    func zoomTo(zoom_ zoom: Double) {
        guard let device else { return }
        let factor = min(max(CGFloat(zoom) * base, device.minAvailableVideoZoomFactor), min(device.maxAvailableVideoZoomFactor, base * 10))
        queue.async { [self] in
            guard (try? device.lockForConfiguration()) != nil else { return }
            device.videoZoomFactor = factor
            device.unlockForConfiguration()
            DispatchQueue.main.async { self.report() }
        }
    }

    func takePhoto(flash: Bool, done: any IosMediaDone) {
        photoDone = done
        let angle = uprightAngle()
        queue.async { [self] in
            let settings = AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg])
            settings.maxPhotoDimensions = photos.maxPhotoDimensions
            if photos.supportedFlashModes.contains(.on) { settings.flashMode = flash ? .on : .off }
            orient(photos, angle)
            photos.capturePhoto(with: settings, delegate: self)
        }
    }

    func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: Error?) {
        let data = error == nil ? photo.fileDataRepresentation().flatMap(UIImage.init(data:)).flatMap(Media.jpeg) : nil
        DispatchQueue.main.async {
            self.photoDone?.done(data: data, ms: 0)
            self.photoDone = nil
        }
    }

    func startVideo(withSound: Bool, torch: Bool) -> Bool {
        if movies.isRecording || movies.connection(with: .video) == nil { return false }
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("video.mov")
        try? FileManager.default.removeItem(at: file)
        let angle = uprightAngle()
        queue.async { [self] in
            if withSound, microphone == nil, let mic = AVCaptureDevice.default(for: .audio), let input = try? AVCaptureDeviceInput(device: mic) {
                session.beginConfiguration()
                if session.canAddInput(input) { session.addInput(input); microphone = input }
                session.commitConfiguration()
            }
            orient(movies, angle)
            if torch, let device, device.hasTorch, (try? device.lockForConfiguration()) != nil {
                device.torchMode = .on
                device.unlockForConfiguration()
            }
            began = Date()
            movies.startRecording(to: file, recordingDelegate: self)
        }
        return true
    }

    func stopVideo(done_ done: any IosMediaDone) {
        if let (data, ms) = pending {
            pending = nil
            return done.done(data: data, ms: ms)
        }
        videoDone = done
        queue.async { [self] in
            if movies.isRecording { movies.stopRecording() } else { DispatchQueue.main.async { self.finishVideo(nil) } }
        }
    }

    func fileOutput(_ output: AVCaptureFileOutput, didFinishRecordingTo url: URL, from connections: [AVCaptureConnection], error: Error?) {
        // Stopping at the time limit counts as finished.
        let finished = (error as NSError?)?.userInfo[AVErrorRecordingSuccessfullyFinishedKey] as? Bool ?? (error == nil)
        if let device, device.hasTorch, (try? device.lockForConfiguration()) != nil {
            device.torchMode = .off
            device.unlockForConfiguration()
        }
        guard finished else {
            try? FileManager.default.removeItem(at: url)
            return DispatchQueue.main.async { self.finishVideo(nil) }
        }
        let mp4 = url.deletingPathExtension().appendingPathExtension("mp4")
        Media.mp4(from: url, to: mp4, whole: false) { ok in
            let data = ok ? try? Data(contentsOf: mp4) : nil
            try? FileManager.default.removeItem(at: url)
            try? FileManager.default.removeItem(at: mp4)
            DispatchQueue.main.async { self.finishVideo(data) }
        }
    }

    private func finishVideo(_ data: Data?) {
        let ms = Int64((Date().timeIntervalSince(began ?? Date())) * 1000)
        // Reached the time limit without being let go: still handed over.
        let done = videoDone
        videoDone = nil
        if let done { done.done(data: data, ms: ms) } else if let data { pending = (data, ms) }
    }

    /// A video that ended by itself (a minute) before the button was let go.
    private var pending: (Data, Int64)?

    func stop() {
        queue.async { [self] in
            if movies.isRecording { movies.stopRecording() }
            session.stopRunning()
        }
    }
}

/// Voice notes: AAC in an .m4a (IosVoiceRecorder in IosOs.kt).
final class VoiceRecorder: NSObject, IosVoiceRecorder {
    private var recorder: AVAudioRecorder?
    private let file = FileManager.default.temporaryDirectory.appendingPathComponent("voice.m4a")
    private var category: AVAudioSession.Category?

    func start() -> Bool {
        cancel()
        let audio = AVAudioSession.sharedInstance()
        category = audio.category
        do {
            try audio.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetoothHFP])
            try audio.setActive(true)
            let recorder = try AVAudioRecorder(url: file, settings: [
                AVFormatIDKey: kAudioFormatMPEG4AAC,
                AVSampleRateKey: 44_100,
                AVNumberOfChannelsKey: 1,
                AVEncoderBitRateKey: 64_000,
            ])
            guard recorder.record(forDuration: 5 * 60) else { restore(); return false }
            self.recorder = recorder
            return true
        } catch {
            restore()
            return false
        }
    }

    func stop(done: any IosMediaDone) {
        guard let recorder else { return done.done(data: nil, ms: 0) }
        let ms = Int64(recorder.currentTime * 1000)
        recorder.stop()
        self.recorder = nil
        restore()
        done.done(data: try? Data(contentsOf: file), ms: ms)
        try? FileManager.default.removeItem(at: file)
    }

    func cancel() {
        recorder?.stop()
        recorder?.deleteRecording()
        if recorder != nil { restore() }
        recorder = nil
    }

    /// Back to how pages play sound.
    private func restore() {
        let audio = AVAudioSession.sharedInstance()
        try? audio.setCategory(category ?? .playback)
        try? audio.setActive(true)
    }
}
