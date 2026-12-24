# Angus Mail / Jakarta Mail memakai refleksi + META-INF/services
# untuk menemukan provider IMAP/SMTP. Jangan di-obfuscate.
-keep class jakarta.mail.** { *; }
-keep class jakarta.activation.** { *; }
-keep class org.eclipse.angus.** { *; }
-keep class com.sun.mail.** { *; }
-dontwarn jakarta.mail.**
-dontwarn jakarta.activation.**
-dontwarn org.eclipse.angus.**
-dontwarn java.awt.**
-dontwarn javax.security.sasl.**
