-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# The crash log stays on the phone and shows these names as they are, since nobody can translate them back there.
-keepnames class * extends java.lang.Throwable
# Which kind of page was open.
-keepnames class dev.mako.vita.code.ui.Route$*
-keepattributes SourceFile,LineNumberTable
