# The native code finds these by name (llm.cpp): never rename or remove them.
-keep interface io.github.ajilis.skyr.llm.TokenSink { *; }
-keep class * implements io.github.ajilis.skyr.llm.TokenSink { *; }
-keepclasseswithmembernames class io.github.ajilis.skyr.llm.NativeLlm { native <methods>; }
