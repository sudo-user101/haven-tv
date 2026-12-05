// Renders the Apex Android TV banner (1280x720 = 320x180 dp at xxxhdpi-ish, scaled by Android).
import AppKit
let args = CommandLine.arguments
let src = NSImage(contentsOfFile: args[1])!
let W: CGFloat = 1280, H: CGFloat = 720
let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: Int(W), pixelsHigh: Int(H), bitsPerSample: 8,
    samplesPerPixel: 4, hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
NSGraphicsContext.saveGraphicsState()
NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
let ctx = NSGraphicsContext.current!.cgContext
// background: the art's own edge colour, with a soft green glow behind the monitor
NSColor(srgbRed: 0x10/255, green: 0x1E/255, blue: 0x1F/255, alpha: 1).setFill()
ctx.fill(CGRect(x: 0, y: 0, width: W, height: H))
let glow = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(),
    colors: [NSColor(srgbRed: 0.16, green: 0.42, blue: 0.27, alpha: 0.55).cgColor, NSColor(srgbRed: 0.06, green: 0.12, blue: 0.12, alpha: 0).cgColor] as CFArray,
    locations: [0, 1])!
ctx.drawRadialGradient(glow, startCenter: CGPoint(x: 330, y: 360), startRadius: 0, endCenter: CGPoint(x: 330, y: 360), endRadius: 420, options: [])
// the monitor art, full height on the left; its dark background melts into ours
let artSize: CGFloat = 700
src.draw(in: CGRect(x: 330 - artSize / 2, y: (H - artSize) / 2, width: artSize, height: artSize), from: .zero, operation: .sourceOver, fraction: 1)
// soften the square's edges into the background
for (x, w, flip) in [(330 - artSize / 2 - 2, CGFloat(90), false), (330 + artSize / 2 - 88, CGFloat(90), true)] {
    let bg = NSColor(srgbRed: 0x10/255, green: 0x1E/255, blue: 0x1F/255, alpha: 1)
    let g = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: [bg.cgColor, bg.withAlphaComponent(0).cgColor] as CFArray, locations: [0, 1])!
    ctx.drawLinearGradient(g, start: CGPoint(x: flip ? x + w : x, y: 0), end: CGPoint(x: flip ? x : x + w, y: 0), options: [])
}
// wordmark
let title = NSAttributedString(string: "Apex", attributes: [
    .font: NSFont.systemFont(ofSize: 150, weight: .semibold), .foregroundColor: NSColor.white, .kern: -2])
title.draw(at: CGPoint(x: 690, y: 330))
let sub = NSAttributedString(string: "Activity Manager", attributes: [
    .font: NSFont.systemFont(ofSize: 52, weight: .medium), .foregroundColor: NSColor(srgbRed: 0.55, green: 0.86, blue: 0.62, alpha: 0.95)])
sub.draw(at: CGPoint(x: 698, y: 262))
NSGraphicsContext.restoreGraphicsState()
try! rep.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: args[2]))
