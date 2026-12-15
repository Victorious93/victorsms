# VictorSMS R8 rules for release builds (Victorious Framework).
# Debug builds are not shrunk. These rules keep what is reached by reflection, JNI or ServiceLoader.
# Built and size-checked in CI only; a shrunk release has NOT been run on a phone yet.

# Matrix Rust SDK: UniFFI bindings call into native code through JNA, which looks up classes,
# fields and callback methods by name.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.matrix.rustcomponents.sdk.** { *; }
-keep class uniffi.** { *; }
# SQLCipher for Android (archive encryption at rest): the native library calls back into these Java classes
# by name through JNI, so R8 must not rename or remove them.
-keep class net.zetetic.database.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**

# Twilio Voice SDK (standard edition): native library calls back into Java classes by name.
-keep class com.twilio.** { *; }
-keep class tvi.webrtc.** { *; }
-dontwarn com.twilio.**
-dontwarn tvi.webrtc.**

# Linphone SDK (voip edition): JNI and reflection-based factory. Loaded by name from SipCalls.
-keep class org.linphone.** { *; }
-dontwarn org.linphone.**
-keep class com.victorious.sms.voip.LinphoneSipEngine { <init>(android.content.Context); }
-keep class com.victorious.sms.voip.SipProvisioningActivity

# Angus Mail / Jakarta Mail and Activation: providers and data handlers are found by ServiceLoader
# and by class name from META-INF files.
-keep class org.eclipse.angus.** { *; }
-keep class jakarta.mail.** { *; }
-keep class jakarta.activation.** { *; }
-keep class com.sun.mail.** { *; }
-dontwarn org.eclipse.angus.**
-dontwarn jakarta.**
-dontwarn javax.security.sasl.**
-dontwarn org.ietf.jgss.**

# jsoup has optional references to re2j.
-dontwarn com.google.re2j.**

# Firebase Messaging and ZXing ship their own consumer rules.

# Keep source file and line numbers so a crash report from a shrunk build can be read.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
