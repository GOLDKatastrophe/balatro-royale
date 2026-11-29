# Known issues

**A gesture bar (home handle) stays on screen during the game.** This is not caused by
Balatro Royale; it happens to any full-screen app. It's a bug in Android's gesture
navigation when a third-party home app is set (Cocoon on the Thor, for example). The
system's app switcher and swipe gestures still come from the built-in Launcher3. When
you return to an app through the app switcher, Launcher3 never hears that you left it.
It then keeps telling the system to draw a second, "rotated" home handle whenever an
app hides the navigation bar. It clears when the screen rotates or when you go home
from the app switcher. Workarounds: press Home and reopen the game from its icon
rather than the app switcher, or turn the device upside down and back (the game
plays in landscape either way up).
