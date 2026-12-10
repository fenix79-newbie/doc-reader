-keep class my.fenix.docreader.MainActivity { *; }
-keep class my.fenix.docreader.DocReaderApp { *; }
-keep class my.fenix.docreader.update.InstallResultReceiver { *; }

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# PDFium bindings are called from native code.
-keep class io.legere.pdfiumandroid.** { *; }

# PdfBox-Android loads parts by reflection and ships optional code paths.
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-keep class com.tom_roush.harmony.** { *; }
-dontwarn com.tom_roush.**
-dontwarn org.bouncycastle.**
-dontwarn com.gemalto.jp2.**
-dontwarn javax.xml.bind.**

-dontwarn org.commonmark.**
-dontwarn kotlinx.coroutines.**
