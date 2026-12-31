# Keep manifest components (activities, service, widget providers)
-keep class com.fourvill.azurewaves.App { *; }
-keep class com.fourvill.azurewaves.ui.MainActivity { *; }
-keep class com.fourvill.azurewaves.ui.NowPlayingActivity { *; }
-keep class com.fourvill.azurewaves.play.PlaybackService { *; }
-keep class com.fourvill.azurewaves.widget.** { *; }
-dontwarn org.checkerframework.**
-dontwarn com.google.errorprone.**
