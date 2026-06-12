# Bay Display Controller

Android application developed in Java for controlling and managing Bay Display information boards through an ESP32-based controller over Wi-Fi.

---

## Overview

Bay Display Controller is designed to manage digital bay information displays used in transportation hubs, bus terminals, railway platforms, parking facilities, industrial environments, and public information systems.

The application enables operators to update bay information, display messages, scrolling announcements, and operational information in real time. The system communicates wirelessly with ESP32-powered display boards, ensuring reliable and instant display synchronization.

---

## Features

### Bay Information Management

* Real-time bay information updates
* Display number management
* Information board control
* Instant content synchronization

### Scrolling Text Management

* Dynamic scrolling message support
* Real-time scrolling updates
* Continuous display refresh
* Announcement display control

### Display Control

* Multi-line display management
* Instant content modification
* Live display synchronization
* Flexible display configuration

### Device Connectivity

* ESP32 connection monitoring
* Wi-Fi connectivity verification
* Network status monitoring

### Real-Time Communication

* HTTP communication with ESP32
* Fast and reliable data transfer
* Instant display updates

### Local Data Persistence

* SharedPreferences integration
* Automatic restoration of saved data
* Persistent application settings

### User Authentication

* Secure login functionality
* Authorized access control

---

## Technology Stack

### Frontend

* Android XML Layouts
* Material Design Components

### Backend Logic

* Java

### Networking

* OkHttp / HTTP Communication

### Local Storage

* SharedPreferences

### Device Communication

* ESP32 Wi-Fi Controller

---

## Project Structure

```text
app/
├── src/main/java
│   ├── LoginActivity.java
│   ├── MainActivity.java
│   ├── SettingsActivity.java
│   └── Utility Classes
│
├── src/main/res
│   ├── layout
│   ├── drawable
│   ├── values
│   └── mipmap
│
├── AndroidManifest.xml
└── build.gradle.kts
```

---

## Requirements

* Android Studio
* Android SDK 24+
* Java 8+
* ESP32 Device
* Wi-Fi Network

---

## Installation

### Clone Repository

```bash
git clone <repository-url>
```

### Open Project

1. Open Android Studio
2. Select Open Existing Project
3. Choose the project folder

### Build Project

```bash
./gradlew build
```

### Run Application

1. Connect an Android device or emulator
2. Click Run in Android Studio

---

## Usage

### Step 1

Launch the application.

### Step 2

Login using authorized credentials.

### Step 3

Connect to the ESP32 Wi-Fi network.

### Step 4

Verify device connectivity status.

### Step 5

Enter bay information and display content.

### Step 6

Configure scrolling messages if required.

### Step 7

Send updated data to the display controller.

### Step 8

Verify updates on the connected display board.

---

## Permissions Used

* INTERNET
* ACCESS_NETWORK_STATE
* ACCESS_WIFI_STATE

---

## Key Functionalities

* Bay information display management
* Scrolling text control
* Real-time display updates
* ESP32 communication
* Wi-Fi connectivity monitoring
* Local data persistence
* User authentication

---

## Use Cases

* Bus Station Bay Displays
* Railway Platform Information Boards
* Parking Bay Management
* Transportation Information Systems
* Digital Signage Systems
* Public Information Displays

---

## Future Enhancements

* Multi-display support
* Centralized monitoring dashboard
* Cloud synchronization
* Scheduled announcements
* Remote display management
* Analytics and reporting

---

## Security Notes

* Store credentials securely.
* Avoid exposing production endpoints publicly.
* Use secure communication methods in production deployments.

---

## Author

Developed for Bay Display Management System.
