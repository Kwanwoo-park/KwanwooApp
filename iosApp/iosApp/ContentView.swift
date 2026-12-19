import UIKit
import SwiftUI
import Shared

struct ContentView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController(rtcFactory: NativeRtcFactory())
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
