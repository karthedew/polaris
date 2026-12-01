/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import org.gradle.api.attributes.java.TargetJvmVersion
import org.gradle.api.plugins.jvm.JvmTestSuite
import org.openapitools.generator.gradle.plugin.tasks.GenerateTask

plugins {
  alias(libs.plugins.openapi.generator)
  id("polaris-server")
  id("org.kordamp.gradle.jandex")
  id("polaris-server-test-runner")
}

val intTestJvmVersion = 21

val icechunkRepositoryModels =
  listOf(
      "CreateIcechunkRepositoryRequest",
      "IcechunkRepository",
      "LoadIcechunkRepositoryResponse",
      "LoadIcechunkRepositoryCredentialsResponse",
      "ListIcechunkRepositoriesResponse",
      "StorageAccessConfig",
    )
    .joinToString(",")

dependencies {
  // The full Polaris server (with this extension assembled in) that the intTest suite runs against.
  polarisServer(project(path = ":polaris-server", configuration = "quarkusRunner"))

  implementation(project(":polaris-core"))
  // CatalogAdapter and other shared catalog service abstractions.
  implementation(project(":polaris-runtime-service"))

  // Dependencies required by the generated Icechunk repository REST API code (mirrors the set
  // used by the polaris-api-catalog-service generated code).
  implementation(platform(libs.iceberg.bom))
  implementation("org.apache.iceberg:iceberg-api")
  implementation("org.apache.iceberg:iceberg-core")

  implementation(libs.jakarta.annotation.api)
  implementation(libs.jakarta.inject.api)
  implementation(libs.jakarta.validation.api)
  implementation(libs.swagger.annotations)
  implementation(libs.guava)

  implementation(libs.jakarta.servlet.api)
  implementation(libs.jakarta.ws.rs.api)

  implementation(platform(libs.micrometer.bom))
  implementation("io.micrometer:micrometer-core")

  implementation(platform(libs.jackson.bom))
  implementation("com.fasterxml.jackson.core:jackson-annotations")
  implementation("com.fasterxml.jackson.core:jackson-core")
  implementation("com.fasterxml.jackson.core:jackson-databind")

  compileOnly(libs.microprofile.fault.tolerance.api)
  compileOnly(libs.jakarta.enterprise.cdi.api)

  compileOnly(project(":polaris-immutables"))
  annotationProcessor(project(":polaris-immutables", configuration = "processor"))

  testImplementation(platform(libs.junit.bom))
  testImplementation("org.junit.jupiter:junit-jupiter")
  testImplementation(libs.assertj.core)

  // Real-manifest handler tests bootstrap services via the runtime-service test fixtures
  // (TestServices), which is the only way to reproduce the strict resolution-manifest behavior
  // that the pure-Mockito unit test cannot.
  testImplementation(testFixtures(project(":polaris-runtime-service")))
  // The credential vending tests mock STS and inspect the session policy.
  testImplementation(platform(libs.awssdk.bom))
  testImplementation("software.amazon.awssdk:sts")
  testImplementation("software.amazon.awssdk:iam-policy-builder")
  testImplementation(project(":polaris-api-management-model"))
  testImplementation(project(":polaris-api-management-service"))
  testImplementation(project(":polaris-api-iceberg-service"))
  testImplementation(project(":polaris-api-catalog-service"))
  testCompileOnly(project(":polaris-immutables"))
  testAnnotationProcessor(project(":polaris-immutables", configuration = "processor"))
}

val rootDir = rootProject.layout.projectDirectory
val specsDir = rootDir.dir("spec")
val templatesDir = rootDir.dir("server-templates")
// Use a different directory than 'generated/', because OpenAPI generator's `GenerateTask` adds the
// whole directory to its task output, but 'generated/' is not exclusive to that task and in turn
// breaks Gradle's caching.
val generatedDir = project.layout.buildDirectory.dir("generated-openapi")
val generatedOpenApiSrcDir = project.layout.buildDirectory.dir("generated-openapi/src/main/java")

openApiGenerate {
  // The OpenAPI generator does NOT resolve relative paths correctly against the Gradle project
  // directory
  inputSpec = specsDir.file("polaris-catalog-apis/icechunk-repositories-api.yaml")
  generatorName = "jaxrs-resteasy"
  outputDir = generatedDir
  // Distinct packages so the generated code does not split-package with
  // polaris-api-catalog-service.
  apiPackage = "org.apache.polaris.service.catalog.icechunk.api"
  modelPackage = "org.apache.polaris.service.catalog.icechunk.types"
  ignoreFileOverride = rootDir.file(".openapi-generator-ignore")
  removeOperationIdPrefix.set(true)
  templateDir = templatesDir
  globalProperties.put("apis", "IcechunkRepositoryApi")
  globalProperties.put("models", icechunkRepositoryModels)
  globalProperties.put("apiDocs", "false")
  globalProperties.put("modelTests", "false")
  configOptions.put("resourceName", "catalog")
  configOptions.put("useTags", "true")
  configOptions.put("useBeanValidation", "true")
  configOptions.put("sourceFolder", "src/main/java")
  configOptions.put("useJakartaEe", "true")
  configOptions.put("generateBuilders", "true")
  configOptions.put("generateConstructorWithAllArgs", "true")
  configOptions.put("hideGenerationTimestamp", "true")
  configOptions.put("openApiNullable", "false")
  additionalProperties.put("apiNamePrefix", "PolarisCatalog")
  additionalProperties.put("apiNameSuffix", "")
  additionalProperties.put("metricsPrefix", "polaris")
  serverVariables.put("basePath", "api/catalog")
  importMappings =
    mapOf(
      "ErrorModel" to "org.apache.iceberg.rest.responses.ErrorResponse",
      "IcebergErrorResponse" to "org.apache.iceberg.rest.responses.ErrorResponse",
      "TableIdentifier" to "org.apache.iceberg.catalog.TableIdentifier",
    )
  // Schemas referenced from the Iceberg spec file are inlined by the generator; give them back
  // their names, so that the import mappings above apply.
  inlineSchemaNameMappings =
    mapOf(
      "listIcechunkRepositories_400_response" to "ErrorModel",
      "listIcechunkRepositories_401_response" to "IcebergErrorResponse",
      "ListIcechunkRepositoriesResponse_identifiers_inner" to "TableIdentifier",
    )
}

listOf("sourcesJar", "compileJava", "processResources").forEach { task ->
  tasks.named(task) { dependsOn("openApiGenerate") }
}

sourceSets { main { java { srcDir(generatedOpenApiSrcDir) } } }

tasks.named<GenerateTask>("openApiGenerate") {
  inputs.dir(templatesDir)
  inputs.dir(specsDir)
  cleanupOutput = true
}

testing {
  suites {
    @Suppress("UnstableApiUsage")
    register<JvmTestSuite>("intTest") {
      dependencies {
        implementation(platform(libs.quarkus.bom))
        // Shared integration-test harness: PolarisIntegrationTestExtension and PolarisClient.
        implementation(project(":polaris-tests"))
        implementation(project(":polaris-runtime-test-common"))
        implementation(project(":polaris-api-management-model"))
        // GenericTable, returned by the GenericTableApi helper.
        implementation(project(":polaris-api-catalog-service"))
        implementation(platform(libs.iceberg.bom))
        implementation("org.apache.iceberg:iceberg-api")
        implementation(libs.jakarta.ws.rs.api)
        // Standalone JAX-RS client runtime and JSON provider: this is a plain-JVM suite talking to
        // an externally-spawned server.
        implementation("org.jboss.resteasy:resteasy-client")
        implementation("org.jboss.resteasy:resteasy-core")
        implementation(platform(libs.jackson.bom))
        implementation("com.fasterxml.jackson.core:jackson-databind")
        implementation("com.fasterxml.jackson.jakarta.rs:jackson-jakarta-rs-json-provider")
        implementation(libs.assertj.core)
      }
      targets {
        all {
          val buildDir = project.layout.buildDirectory
          testTask.configure {
            environment(
              "AWS_REGION",
              providers.environmentVariable("AWS_REGION").getOrElse("us-west-2"),
            )
            environment(mapOf("POLARIS_BOOTSTRAP_CREDENTIALS" to "POLARIS,test-admin,test-secret"))
            jvmArgs("--add-exports", "java.base/sun.nio.ch=ALL-UNNAMED")
            systemProperty("java.security.manager", "allow")
            maxParallelForks = 1

            val buildDirFile = buildDir.get().asFile
            val logsDir = buildDirFile.resolve("logs")

            doFirst {
              logsDir.deleteRecursively()
              buildDirFile.resolve("quarkus.log").delete()
            }

            withPolarisServer(configurations.polarisServer) {
              environment.put(
                "AWS_REGION",
                providers.environmentVariable("AWS_REGION").orElse("us-west-2"),
              )
              environment.putAll(
                mapOf("POLARIS_BOOTSTRAP_CREDENTIALS" to "POLARIS,test-admin,test-secret"),
              )
              systemProperties.putAll(
                mapOf(
                  "quarkus.log.file.path" to logsDir.resolve("polaris.log").absolutePath,
                  "polaris.features.\"ENABLE_ICECHUNK_REPOSITORIES\"" to "true",
                  "polaris.features.\"SUPPORTED_CATALOG_STORAGE_TYPES\"" to "[\"FILE\"]",
                  "polaris.features.\"ALLOW_INSECURE_STORAGE_TYPES\"" to "true",
                  "polaris.readiness.ignore-severe-issues" to "true",
                ),
              )
            }
          }
        }
      }
    }
  }
}

listOf("intTestCompileClasspath", "intTestRuntimeClasspath").forEach {
  configurations.named(it) {
    attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, intTestJvmVersion)
  }
}
