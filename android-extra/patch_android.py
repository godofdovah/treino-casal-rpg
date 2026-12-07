import re, sys, pathlib
root = pathlib.Path(sys.argv[1])
man = root / 'app/src/main/AndroidManifest.xml'
s = man.read_text()
perms = ['READ_STEPS', 'READ_EXERCISE', 'READ_ACTIVE_CALORIES_BURNED', 'READ_TOTAL_CALORIES_BURNED', 'READ_DISTANCE']
bloco = '\n'.join(f'    <uses-permission android:name="android.permission.health.{p}" />' for p in perms)
bloco += '\n    <queries>\n        <package android:name="com.google.android.apps.healthdata" />\n    </queries>\n'
s = s.replace('</manifest>', bloco + '</manifest>')
atividade = '''
        <activity
            android:name="com.fit_up.health.capacitor.PermissionsRationaleActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE" />
            </intent-filter>
        </activity>
        <activity-alias
            android:name="ViewPermissionUsageActivity"
            android:exported="true"
            android:targetActivity="com.fit_up.health.capacitor.PermissionsRationaleActivity"
            android:permission="android.permission.START_VIEW_PERMISSION_USAGE">
            <intent-filter>
                <action android:name="android.intent.action.VIEW_PERMISSION_USAGE" />
                <category android:name="android.intent.category.HEALTH_PERMISSIONS" />
            </intent-filter>
        </activity-alias>
'''
s = s.replace('</application>', atividade + '    </application>')
man.write_text(s)
var = root / 'variables.gradle'
v = var.read_text()
v = re.sub(r'minSdkVersion\s*=\s*\d+', 'minSdkVersion = 26', v)
var.write_text(v)
print(s); print(v)

# assinatura fixa: toda versão nova instala por cima da anterior
import shutil
app = root / 'app'
shutil.copy(pathlib.Path(__file__).parent / 'debug.keystore', app / 'treino.keystore')
g = app / 'build.gradle'
t = g.read_text()
assin = '''android {
    signingConfigs {
        debug {
            storeFile file('treino.keystore')
            storePassword 'android'
            keyAlias 'androiddebugkey'
            keyPassword 'android'
        }
    }
'''
t = t.replace('android {', assin, 1)
g.write_text(t)
print(t[:600])

# ---- atualização em segundo plano (passos e kcal de hora em hora) ----
nat = pathlib.Path(__file__).parent / 'native'
pkg = app / 'src/main/java/com/godofdovah/treinorpg'
for f in nat.glob('*.kt'):
    shutil.copy(f, pkg / f.name)
(pkg / 'MainActivity.java').write_text('''package com.godofdovah.treinorpg;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(SyncFundoPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
''')
m = man.read_text()
m = m.replace('</manifest>', '    <uses-permission android:name="android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND" />\n    <uses-permission android:name="android.permission.CAMERA" />\n    <uses-feature android:name="android.hardware.camera" android:required="false" />\n</manifest>')
man.write_text(m)
rb = root / 'build.gradle'
r = rb.read_text()
r = re.sub(r"(classpath 'com\.android\.tools\.build:gradle:[^']+')", r"\1\n        classpath 'org.jetbrains.kotlin:kotlin-gradle-plugin:2.2.20'", r, count=1)
rb.write_text(r)
t = g.read_text()
t = t.replace("apply plugin: 'com.android.application'", "apply plugin: 'com.android.application'\napply plugin: 'org.jetbrains.kotlin.android'", 1)
t = t.replace("dependencies {", '''dependencies {
    implementation "androidx.work:work-runtime-ktx:2.10.5"
    implementation "androidx.health.connect:connect-client:1.2.0-alpha01"
    implementation "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2"''', 1)
t += '''
kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21
    }
}
'''
g.write_text(t)
print(r); print(t)
