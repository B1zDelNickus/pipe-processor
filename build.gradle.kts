/**
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17;

plugins {
    kotlin("multiplatform") version "2.1.21"
    `maven-publish`
    jacoco
}

repositories {
    mavenCentral()
}

group = "ru.avasilevich"
version = "0.2.0"

jacoco {
    toolVersion = "0.8.13"
}

kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(JVM_17)
        }

        testRuns["test"].executionTask.configure {
            useJUnitPlatform()
        }
    }

    sourceSets {
        val junit5Version: String by project
        val coroutinesVersion: String by project

        val commonMain by getting {
            dependencies {
                implementation(kotlin("stdlib-common"))
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:$coroutinesVersion")
            }
        }
        val commonTest by getting {
            dependencies {
                implementation(kotlin("test-common"))
                implementation(kotlin("test-annotations-common"))
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:$coroutinesVersion")
            }
        }
        val jvmMain by getting {
            dependencies {
                implementation(kotlin("stdlib-jdk8"))
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:$coroutinesVersion")
            }
        }
        val jvmTest by getting {
            dependencies {
                implementation(kotlin("test"))
                implementation("org.junit.jupiter:junit-jupiter-api:$junit5Version")
                implementation("org.junit.jupiter:junit-jupiter-params:$junit5Version")
                implementation("org.junit.jupiter:junit-jupiter-engine:$junit5Version")
                implementation("com.google.code.gson:gson:2.13.1")
            }
        }

        all {
            languageSettings {
                languageVersion = "2.1"
                apiVersion = "2.1"
                progressiveMode = true
            }
        }
    }
}

tasks.withType<JacocoReport>().configureEach {
    dependsOn(tasks.matching { it.name == "jvmTest" })
    additionalSourceDirs.setFrom(kotlin.jvm().compilations["main"].defaultSourceSet.kotlin.sourceDirectories)
    sourceDirectories.setFrom(kotlin.jvm().compilations["main"].defaultSourceSet.kotlin.sourceDirectories)
    classDirectories.setFrom(kotlin.jvm().compilations["main"].output.classesDirs)
    executionData.setFrom(
        fileTree(project.layout.buildDirectory) {
            include("jacoco/*.exec")
        }
    )
    reports {
        xml.required.set(true)
        xml.outputLocation.set(file("${layout.buildDirectory.get().asFile}/reports/jacoco/report.xml"))
        html.required.set(false)
        csv.required.set(false)
    }
}
