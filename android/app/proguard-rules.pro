# StarControl keeps no reflection-based entry points of its own: the release build does not
# enable shrinking, so this file only documents intent for anyone who turns it on.
#
# If minification is enabled, keep the JSON codec: org.json is a platform class, but the
# protocol layer names fields reflectively through JSONObject#opt*.
-keep class io.github.iamliuxiaozhen.starcontrol.protocol.** { *; }
