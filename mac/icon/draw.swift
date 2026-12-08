// Draws Spellsy's Mac icon (1024×1024 PNG): the phone's white sparkle on the green #0F6E56 tile.
// Run: swift icon/draw.swift icon/icon-1024.png   (build.sh turns it into Spellsy.icns)
import AppKit

let size: CGFloat = 1024
let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: Int(size), pixelsHigh: Int(size), bitsPerSample: 8,
                           samplesPerPixel: 4, hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
let ctx = NSGraphicsContext.current!.cgContext

// macOS icon grid: an 824pt tile centred on the 1024 canvas, with a soft shadow below.
let tile = CGRect(x: 100, y: 100, width: 824, height: 824)
let tilePath = CGPath(roundedRect: tile, cornerWidth: 185, cornerHeight: 185, transform: nil)
ctx.saveGState()
ctx.setShadow(offset: CGSize(width: 0, height: -12), blur: 28, color: NSColor.black.withAlphaComponent(0.3).cgColor)
ctx.addPath(tilePath)
ctx.setFillColor(NSColor(red: 0x0F / 255, green: 0x6E / 255, blue: 0x56 / 255, alpha: 1).cgColor)
ctx.fillPath()
ctx.restoreGState()

// A faint top highlight, like other Mac icons.
ctx.saveGState()
ctx.addPath(tilePath)
ctx.clip()
let shine = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(),
                       colors: [NSColor.white.withAlphaComponent(0.14).cgColor, NSColor.white.withAlphaComponent(0).cgColor] as CFArray,
                       locations: [0, 1])!
ctx.drawLinearGradient(shine, start: CGPoint(x: 512, y: 924), end: CGPoint(x: 512, y: 500), options: [])
ctx.restoreGState()

// The sparkle from res/drawable/ic_sparkle.xml (24×24 viewport, y pointing down), as absolute points.
let shapes: [[(CGFloat, CGFloat)]] = [
    [(19, 9), (20.25, 6.25), (23, 5), (20.25, 3.75), (19, 1), (17.75, 3.75), (15, 5), (17.75, 6.25)],
    [(11.5, 9.5), (9, 4), (6.5, 9.5), (1, 12), (6.5, 14.5), (9, 20), (11.5, 14.5), (17, 12)],
    [(19, 15), (17.75, 17.75), (15, 19), (17.75, 20.25), (19, 23), (20.25, 20.25), (23, 19), (20.25, 17.75)],
]
let scale: CGFloat = 20  // 22 units wide → 440px, about the same share of the tile as on the phone
let sparkle = CGMutablePath()
for shape in shapes {
    let points = shape.map { CGPoint(x: 512 + ($0.0 - 12) * scale, y: 512 - ($0.1 - 12) * scale) }
    sparkle.addLines(between: points)
    sparkle.closeSubpath()
}
ctx.addPath(sparkle)
ctx.setFillColor(.white)
ctx.fillPath()

NSGraphicsContext.current = nil
try! rep.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: CommandLine.arguments[1]))
