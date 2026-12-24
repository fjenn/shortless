import AVFoundation
import PhotosUI
import Shared
import UniformTypeIdentifiers
import UIKit

/// Photos and videos the way sites take them: standing upright in their pixels, without a note
/// about turning or mirroring, which sites that work frame by frame ignore.
enum Media {
    /// At most 3200 on the long side.
    static func jpeg(_ image: UIImage) -> Data? {
        let pixels = CGSize(width: image.size.width * image.scale, height: image.size.height * image.scale)
        guard pixels.width > 0, pixels.height > 0 else { return nil }
        let scale = min(1, 3200 / max(pixels.width, pixels.height))
        let size = CGSize(width: (pixels.width * scale).rounded(), height: (pixels.height * scale).rounded())
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: size, format: format).jpegData(withCompressionQuality: 0.92) { _ in
            image.draw(in: CGRect(origin: .zero, size: size))
        }
    }

    /// A 720x1280 H.264 MP4 of at most a minute. [whole]: all of the picture, with black around
    /// it if it has another shape (from the library); otherwise it fills the frame, as the
    /// camera showed it.
    static func mp4(from url: URL, to mp4: URL, whole: Bool, done: @escaping @Sendable (Bool) -> Void) {
        try? FileManager.default.removeItem(at: mp4)
        let asset = AVURLAsset(url: url)
        guard let track = asset.tracks(withMediaType: .video).first,
              let export = AVAssetExportSession(asset: asset, presetName: AVAssetExportPresetHighestQuality) else { return done(false) }
        let frame = CGSize(width: 720, height: 1280)
        let turn = track.preferredTransform
        let box = CGRect(origin: .zero, size: track.naturalSize).applying(turn)
        guard box.width > 0, box.height > 0 else { return done(false) }
        let across = frame.width / box.width, down = frame.height / box.height
        let scale = whole ? min(across, down) : max(across, down)
        let layer = AVMutableVideoCompositionLayerInstruction(assetTrack: track)
        layer.setTransform(turn
            .concatenating(CGAffineTransform(translationX: -box.midX, y: -box.midY))
            .concatenating(CGAffineTransform(scaleX: scale, y: scale))
            .concatenating(CGAffineTransform(translationX: frame.width / 2, y: frame.height / 2)), at: .zero)
        let length = CMTimeMinimum(asset.duration, CMTime(seconds: 60, preferredTimescale: 600))
        let instruction = AVMutableVideoCompositionInstruction()
        instruction.timeRange = CMTimeRange(start: .zero, duration: asset.duration)
        instruction.layerInstructions = [layer]
        let composition = AVMutableVideoComposition()
        composition.renderSize = frame
        composition.frameDuration = CMTime(value: 1, timescale: 30)
        composition.instructions = [instruction]
        // HDR from the camera roll becomes ordinary colour, which every phone shows.
        composition.colorPrimaries = AVVideoColorPrimaries_ITU_R_709_2
        composition.colorTransferFunction = AVVideoTransferFunction_ITU_R_709_2
        composition.colorYCbCrMatrix = AVVideoYCbCrMatrix_ITU_R_709_2
        export.videoComposition = composition
        export.timeRange = CMTimeRange(start: .zero, duration: length)
        export.outputURL = mp4
        export.outputFileType = .mp4
        export.shouldOptimizeForNetworkUse = true
        export.exportAsynchronously { done(export.status == .completed) }
    }
}

/// The photo library: one photo or video. The system's picker needs no permission.
final class LibraryPicker: NSObject, PHPickerViewControllerDelegate {
    private static var current: LibraryPicker?
    private let picked: any IosPicked

    private init(_ picked: any IosPicked) { self.picked = picked }

    static func show(over root: UIViewController, picked: any IosPicked) {
        var config = PHPickerConfiguration()
        config.filter = .any(of: [.images, .videos])
        config.selectionLimit = 1
        config.preferredAssetRepresentationMode = .compatible
        let picker = PHPickerViewController(configuration: config)
        let me = LibraryPicker(picked)
        current = me
        picker.delegate = me
        // Full screen, so it can't be swiped away without an answer.
        picker.modalPresentationStyle = .fullScreen
        root.present(picker, animated: true)
    }

    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true)
        LibraryPicker.current = nil
        let picked = self.picked
        guard let item = results.first?.itemProvider else { return picked.cancelled() }
        picked.chosen()
        let finish = { (data: Data?, video: Bool, sound: Bool) in
            DispatchQueue.main.async { picked.done(data: data, video: video, sound: sound) }
        }
        if item.hasItemConformingToTypeIdentifier(UTType.movie.identifier) {
            _ = item.loadFileRepresentation(forTypeIdentifier: UTType.movie.identifier) { url, _ in
                guard let url else { return finish(nil, true, false) }
                // The file is gone once this returns, so it moves to ours first.
                let folder = FileManager.default.temporaryDirectory
                let own = folder.appendingPathComponent("picked." + (url.pathExtension.isEmpty ? "mov" : url.pathExtension))
                let mp4 = folder.appendingPathComponent("picked-ready.mp4")
                try? FileManager.default.removeItem(at: own)
                guard (try? FileManager.default.copyItem(at: url, to: own)) != nil else { return finish(nil, true, false) }
                let sound = !AVURLAsset(url: own).tracks(withMediaType: .audio).isEmpty
                Media.mp4(from: own, to: mp4, whole: true) { ok in
                    let data = ok ? try? Data(contentsOf: mp4) : nil
                    try? FileManager.default.removeItem(at: own)
                    try? FileManager.default.removeItem(at: mp4)
                    finish(data, true, sound)
                }
            }
        } else {
            _ = item.loadDataRepresentation(forTypeIdentifier: UTType.image.identifier) { data, _ in
                finish(data.flatMap(UIImage.init(data:)).flatMap(Media.jpeg), false, false)
            }
        }
    }
}
