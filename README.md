# NANG AI EDITOR
Native Android starter project for an AI-assisted video-editing workflow.

## Build APK
GitHub Actions runs on push to main/master or manual dispatch. Open the Actions tab and download the artifact named `nang-ai-editor-debug-apk`.

## Current scope
- Android Compose starter UI.
- Chat interface with OpenAI-compatible Chat Completions endpoint and Gemini generateContent.
- Basic configuration fields for provider, model, endpoint, API key.
- Placeholder Video Studio and CapCut Agent screens.

## Not implemented in this starter
- Automatic CapCut timeline editing.
- Accessibility-based CapCut control.
- MediaProjection vision pipeline.
- FFmpeg rendering/export.
- Secure persistent API key vault / backend proxy.
- Separate provider adapters for Claude, DeepSeek and xAI.

Do not ship API keys inside a shared APK. Use a backend proxy and user consent before adding screen capture or UI automation.
