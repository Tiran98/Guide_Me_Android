# GuideMe - Android Navigation Assistant for Blind Users

GuideMe is a Java-based Android application designed to help blind users navigate sidewalks safely using voice commands and audio feedback exclusively. The app provides real-time obstacle detection and voice guidance to ensure safe navigation.

## Features

### Core Functionality

- **Voice-First Interface**: Complete control through voice commands
- **Text-to-Speech Guidance**: All feedback provided via audio
- **Real-time Obstacle Detection**: Camera-based detection with immediate alerts
- **Vibration Feedback**: Haptic feedback for different scenarios
- **Bilingual Support**: English and Sinhala language support

### User Flow

1. **Language Selection**: Voice-activated language selection (English/Sinhala)
2. **Onboarding**: First-time user guidance with voice instructions
3. **Navigation**: Voice command-controlled navigation assistance
   - "Start guide" - Begin navigation
   - "Stop guide" - End navigation session

### Accessibility Features

- Large text and high contrast design
- Complete voice control
- Comprehensive audio feedback
- Vibration patterns for different alerts
- Screen reader compatibility

## Technical Architecture

### Languages & Framework

- **Primary Language**: Java (Android SDK)
- **Target Platform**: Android (API 21+)
- **Architecture**: Service-based with background navigation processing

### Key Components

#### Activities

- `LanguageSelectionActivity` - Initial language selection
- `OnboardingActivity` - First-time user guidance
- `MainActivity` - Main navigation interface

#### Services

- `VoiceCommandService` - Speech recognition and command processing
- `TextToSpeechService` - Audio feedback generation
- `NavigationService` - Background navigation processing and obstacle detection

#### Models

- `LanguagePreference` - Language settings management
- `NavigationState` - Navigation session state
- `ObstacleDetectionResult` - Obstacle detection data

#### Utilities

- `PermissionUtils` - Runtime permission management
- `PreferenceManager` - Settings and preferences
- `VibrationUtils` - Haptic feedback patterns

### Camera Integration

- **Camera X** for camera lifecycle management
- **Real-time Image Analysis** for obstacle detection
- **Background Processing** for continuous monitoring

### ML Model Integration

The app is designed to integrate with machine learning models for obstacle detection:

- TensorFlow Lite support included
- Modular design allows easy model integration
- Currently includes simulation for development and testing

## Permissions Required

- **Camera** - For obstacle detection
- **Microphone** - For voice commands
- **Vibrate** - For haptic feedback
- **Internet** - For potential future updates
- **Wake Lock** - To keep screen active during navigation

## Setup Instructions

### Prerequisites

- Android Studio or VS Code with Android extensions
- Android SDK (API 21 or higher)
- JDK 8 or higher
- Android device or emulator for testing

### Building the Project

1. Clone the repository
2. Open in Android Studio or VS Code
3. Sync Gradle dependencies
4. Build and run on device/emulator

### Required Extensions (VS Code)

```
adelphes.android-dev-ext
diemasmichiels.emulate
```

### Gradle Dependencies

- AndroidX libraries for modern Android development
- Camera X for camera functionality
- TensorFlow Lite for ML model support
- Material Design components

## Usage Instructions

### For Users

1. **Install** the app on your Android device
2. **Grant permissions** when prompted (camera, microphone, vibration)
3. **Select language** by saying "English" or "Sinhala"
4. **Complete onboarding** by following voice instructions
5. **Start navigation** by saying "start guide"
6. **Keep phone** in shirt pocket with camera facing forward
7. **Follow audio guidance** and feel for vibration alerts
8. **Stop navigation** by saying "stop guide"

### Voice Commands

- **"English"** or **"Sinhala"** - Language selection
- **"Next"** - Continue during onboarding
- **"Start guide"** - Begin navigation session
- **"Stop guide"** - End navigation session

### Vibration Patterns

- **Short pulse** - Command recognized
- **Three pulses** - Obstacle detected
- **Two long pulses** - Sidewalk deviation
- **Single pulse** - Navigation start/stop

## Development Notes

### Accessibility Considerations

- All UI elements have proper content descriptions
- Focus management for screen readers
- High contrast colors and large text
- Voice-first interaction design

### Future Enhancements

- Machine learning model integration for advanced obstacle detection
- GPS integration for route guidance
- Cloud-based language packs
- Customizable voice commands
- Integration with accessibility services

### Testing

- Test with TalkBack enabled
- Test on various Android versions
- Test camera functionality in different lighting
- Test voice recognition with background noise

## Code Structure

```
app/
├── src/main/
│   ├── java/com/guideme/navigation/
│   │   ├── activities/          # UI Activities
│   │   ├── services/           # Background Services
│   │   ├── models/             # Data Models
│   │   └── utils/              # Utility Classes
│   ├── res/
│   │   ├── layout/             # XML Layouts
│   │   ├── values/             # Strings, Colors, Styles
│   │   └── drawable/           # Icons and Graphics
│   └── AndroidManifest.xml     # App Configuration
├── build.gradle               # App Dependencies
└── proguard-rules.pro         # Code Obfuscation Rules
```

## Contributing

1. Follow Android development best practices
2. Maintain accessibility standards
3. Test thoroughly with accessibility tools
4. Document all voice commands and interactions
5. Ensure proper error handling and user feedback

## License

This project is designed to help visually impaired users navigate safely. Please use responsibly and consider contributing to accessibility improvements.

## Support

For issues, questions, or contributions, please follow standard Android development practices and accessibility guidelines.
