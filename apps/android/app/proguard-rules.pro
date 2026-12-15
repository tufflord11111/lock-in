# Lock-In Android release rules. Most libraries ship their own (kotlinx-serialization, Firebase, Compose).

# The parrot manifest classes are read with kotlinx-serialization's generated serializers; keep their names
# readable in crash reports.
-keepattributes SourceFile,LineNumberTable

# review-ktx refers to a Play services annotation that only exists at compile time.
-dontwarn com.google.android.gms.common.annotation.NoNullnessRewrite

# Credential Manager loads its Play services provider by reflection (androidx.credentials docs).
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** {
  *;
}
