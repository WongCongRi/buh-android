# Release R8 rules. Libraries ship their own (Firebase, WorkManager, kotlinx.serialization, Coil);
# Firestore is read and written as maps only, so no model classes need keeping.

# Credential Manager finds its Play Services provider by reflection.
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }

# kotlinx.serialization: generated serializers are found through these attributes.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
