pluginManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Copia de Maven Central mantenida por Google. Va primero porque Central rechaza descargas (error 429)
        // cuando recibe muchas desde servidores compartidos, como los de GitHub.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        // sherpa-onnx publica su AAR solo como archivo adjunto de cada versión en GitHub.
        ivy("https://github.com/k2-fsa/sherpa-onnx/releases/download") {
            patternLayout { artifact("v[revision]/[artifact]-[revision].[ext]") }
            metadataSources { artifact() }
            content { includeGroup("com.k2fsa.sherpa") }
        }
    }
}
rootProject.name = "traductor-en-vivo"
include(":app")
include(":reproductor")
