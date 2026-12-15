# Правила keep (minify выключен, но правила оставлены на случай включения).
-keep class dev.vertiplay.IPrivilegedService { *; }
-keep class dev.vertiplay.IPrivilegedService$* { *; }
-keep class dev.vertiplay.IServiceCallback { *; }
-keep class dev.vertiplay.IServiceCallback$* { *; }
# UserService создаётся Shizuku по имени класса
-keep class dev.vertiplay.shizuku.UserService { *; }
-keep class dev.vertiplay.shizuku.RawInvoker { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class org.lsposed.hiddenapibypass.** { *; }
# Рефлексия по скрытым API
-keepattributes *Annotation*,Signature,InnerClasses
