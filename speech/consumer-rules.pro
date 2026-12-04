# The native code finds these by name (speech.cpp): never rename or remove them.
-keep class io.github.ajilis.skyr.speech.NativeTimed { *; }
-keepclasseswithmembernames class io.github.ajilis.skyr.speech.NativeSpeech { native <methods>; }
