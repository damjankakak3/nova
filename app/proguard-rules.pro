# WebRTC is called from native code by name.
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

-dontwarn org.bouncycastle.**
