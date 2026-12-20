MHX Loader  (floating box used by the generated modules)
Stand-alone Gradle project: nothing here touches the other apps. Needs internet: it checks the password on your server.
Build: GitHub Actions -> "Build MHX Loader" (.github/workflows/loader.yml)  ->  download artifact MHX-Loader-apk
Then upload that .apk in the admin page: MHX AI Backend -> "MHX Loader APK". It is bundled into every module you generate.
