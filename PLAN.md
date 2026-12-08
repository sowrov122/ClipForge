# CLIPFORGE (ওয়ার্কিং নাম) — Android Video Editor

লক্ষ্য: দরকারি এডিটিং ফিচার + Export-এ সব অপশন Max, কোনো watermark বা paywall নেই।

## Tech Stack
- Kotlin + Jetpack Compose (UI)
- AndroidX Media3: ExoPlayer (preview), Transformer (export), Effects
- OpenGL ES / GLSL (filters, adjust)
- Room (project save), DataStore (settings)
- Min SDK 26, Target SDK 35

## Gradle dependencies (Phase 1)
```kotlin
val media3 = "1.5.1"
implementation("androidx.media3:media3-exoplayer:$media3")
implementation("androidx.media3:media3-transformer:$media3")
implementation("androidx.media3:media3-effect:$media3")
implementation("androidx.media3:media3-ui:$media3")
implementation("androidx.media3:media3-common:$media3")
implementation("androidx.activity:activity-compose:1.9.3")
implementation("androidx.room:room-ktx:2.6.1")
```

## Package Structure
```
com.clipforge/
├─ MainActivity.kt
├─ ui/
│  ├─ home/        HomeScreen (New project, Projects list)
│  ├─ picker/      MediaPickerScreen
│  ├─ editor/      EditorScreen, Timeline, ToolBar
│  ├─ export/      ExportSheet (Resolution/FPS/Bitrate)
│  └─ theme/
├─ data/
│  ├─ model/       Project, Track, Clip, Effect
│  └─ db/          Room DAO
├─ engine/
│  ├─ PlayerController.kt
│  ├─ ExportManager.kt     (Media3 Transformer)
│  ├─ CodecCapabilities.kt (MediaCodecInfo check)
│  └─ effects/             Filters, Speed, Crop
└─ ai/            (Phase 4)
```

## Data Model (সংক্ষেপে)
- Project(id, name, tracks, aspectRatio, createdAt)
- Track(type: VIDEO|AUDIO|TEXT|OVERLAY, clips)
- Clip(uri, startMs, endMs (source trim), timelineStartMs, speed, volume, effects)

## Export Screen (Max)
| অপশন | মান |
|---|---|
| Resolution | 480p, 540p, 720p, 1080p, 2K, 4K (ডিভাইস সাপোর্ট অনুযায়ী) |
| Frame rate | 24, 25, 30, 50, 60 |
| Bitrate | 5–100+ Mbps স্লাইডার |
| Codec | H.264 / H.265 |
| Watermark | কখনো না |
| File size | লাইভ হিসাব = bitrate × duration ÷ 8 |
| GIF | আলাদা ট্যাব |

`CodecCapabilities` দিয়ে `MediaCodecInfo.VideoCapabilities` থেকে সর্বোচ্চ width/height/fps/bitrate চেক করে যেটা ফোন পারে না সেটা disable দেখানো হবে।

## Phases
### Phase 1 — MVP (২–৩ সপ্তাহ)
- [ ] প্রজেক্ট সেটআপ, থিম
- [ ] Home স্ক্রিন + Media picker
- [ ] Editor: ExoPlayer preview + play/pause + seek
- [ ] একক ট্র্যাক টাইমলাইন (thumbnails, playhead)
- [ ] Split, Delete, Trim, Volume, Mute
- [ ] Export sheet + Media3 Transformer export

### Phase 2 — মূল এডিটিং (৩–৪ সপ্তাহ)
- [ ] মাল্টি-ট্র্যাক টাইমলাইন
- [ ] Text, Stickers, Overlay, Audio add
- [ ] Speed, Reverse, Freeze, Crop, Aspect ratio, Background

### Phase 3 — পলিশ (৩ সপ্তাহ)
- [x] Filters, Adjust (+ fade in/out)  - [ ] Animations, Transitions
- [x] Undo/Redo, Project save/restore (auto-save)

### Phase 4 — AI (৪+ সপ্তাহ)
- [ ] Auto captions (Whisper)
- [ ] Noise reduction (RNNoise)
- [ ] Upscale (ঐচ্ছিক, ভারী)

## নিয়ম
- CapCut-এর নাম, আইকন, UI অ্যাসেট কপি করা যাবে না। নিজের ডিজাইন।
- মিউজিক/স্টিকার ফ্রি-লাইসেন্স সোর্স থেকে (Pixabay, Freesound)।
- আগে কাজ করে, পরে সুন্দর।
