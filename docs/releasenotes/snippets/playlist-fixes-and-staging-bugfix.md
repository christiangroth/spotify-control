* Playlist track replacement fixes no longer insert duplicate tracks when a target track is already present or targeted by multiple replacements.
* Long-running playlist updates now refresh the Spotify access token before each request so fixes no longer fail with 401 after about an hour.
* "Start of the Road" now skips compilations, live releases, live tracks, and remasters, and only stages tracks whose song does not already exist on an earlier release of the artist.
