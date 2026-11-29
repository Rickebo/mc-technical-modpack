# Background Minecraft tests

Run client game tests with `scripts/test-client.sh MODULE [GRADLE_ARGS...]`.
The wrapper uses a virtual X11 display and the silent OpenAL null backend.

For any other background Minecraft test launch, unset `WAYLAND_DISPLAY`, set
`SDL_VIDEODRIVER=x11`, and set `ALSOFT_DRIVERS=null`. A hidden window alone does
not prevent its audio from reaching the user's normal sound device.

Keep the user's running Minecraft instance, audio settings, and configuration
separate from test instances. Do not mute or reconfigure their game to silence
tests.
