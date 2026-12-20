# phiola Architecture

![](phiola-arch.svg)

Command chain

```mermaid
flowchart LR
	exe -->|libphiola| core
	exe -->|add,play| queue --> track
	track -->|play_guard| exe
	queue -->|"q_on_change()"| exe
```

Playback

```mermaid
flowchart LR
	file --> format --> decoder --> filters1 --> ui --> filters2 --> converter --> adev.play
```

Radio Playback

```mermaid
flowchart LR
	netmill --> http --> icy --> format --> ... --> adev.play
```

Radio Playback+Recording

```mermaid
flowchart LR
	netmill --> http --> icy --> tee --> format --> ... --> adev.play
	tee -.->|ring| tee-brg --> file
```

Recording

```mermaid
flowchart LR
	adev.rec --> converter --> filters --> ui --> encoder --> format --> file
```

Conversion

```mermaid
flowchart LR
	ifile --> iformat --> decoder --> converter --> filters1 --> ui --> filters2 --> encoder --> oformat --> ofile
```

Server

```mermaid
flowchart LR
	file --> iformat --> decoder --> converter --> provider -->|ring| consumer --> encoder --> oformat --> http -->|ring| netmill
```

Directory/Playlist Expansion

```mermaid
flowchart LR
	queue -->|playlist/dir ?| track -->|playlist| file --> zstd --> m3u --> queue
	track -->|dir| dir --> queue
```

HTTP Remote Control

```mermaid
flowchart LR
	file --> ... --> http-ctl --> next["..."] --> adev.play
	JS -->|API| netmill -.->|HTTP session| http-ctl-server -->|cmd| http-ctl
```

## Android Playback and Playlist Management

Playlist Management

```mermaid
flowchart LR
	libphiola
	JNI
	MainActivity
	Queue
	MediaSvc

	MainActivity --> Queue -->|"PhiolaQueue[] → Phiola.qu*()"| JNI

	libphiola -->|"qu_on_change()"| JNI -->|"Phiola.QueueCallback"| Queue
	Queue -->|"QueueNotify"| MainActivity
	Queue -->|"QueueNotify"| MediaSvc
```

Playlist Display

```mermaid
flowchart LR
	PlaylistAdapter --> Queue -->|Phiola.quDisplayLine| JNI --> queue -->|rows| Queue -->|cache| Queue -->|row| PlaylistAdapter
```

Playback

```mermaid
flowchart LR
	libphiola
	JNI
	Core
	MainActivity
	Queue
	Track
	TrackCtlDirect
	TrackCtlSys
	MediaSvc
	PlaySvc
	MediaBrowserCompat
	MediaControllerCompat
	SysAudio
	AudioFocusRequest
	BroadcastReceiver

	MainActivity --> Queue -->|"Phiola.quCmd()"| JNI
	MainActivity --> TrackCtlDirect
	TrackCtlDirect -->|next,prev| Queue
	TrackCtlDirect -->|pause,seek| Track

	libphiola -->|phi_play_*| JNI -->|Phiola.Callbacks| Core --> Track
	Track -->|PlaybackObserver| MainActivity
	Track -->|PlaybackObserver| Queue
	Track -->|PlaybackObserver| PlaySvc
	Track -->|PlaybackObserver| MediaSvc

	MainActivity --> TrackCtlSys
	TrackCtlSys --> MediaBrowserCompat
	TrackCtlSys -->|next,prev| MediaControllerCompat -->|MediaSessionCompat| MediaSvc

	AudioFocusRequest --> SysAudio
	BroadcastReceiver --> SysAudio -->|Callback| Core --> Track
```


## Playback Track

Start next track when the current one is almost finished.

```mermaid
sequenceDiagram
	participant file
	participant qa as q_agent
	participant ...
	participant adev

	Note over qa: Prepare meta data
	file->>qa: EOF
	qa-->>file: no seek request
	file->>qa: PHI_DONE
	Note over qa: start next track
	qa->>adev:
	Note over adev: drain
	...->>adev: [next track]
	Note over adev: [current track] PHI_FSTOP=1
	Note over adev: write data
	...->>adev: [current track]
	Note over adev: [case 1] PHI_FSTOP -> PHI_FIN
	Note over adev: [case 2] drain -> PHI_DONE
```


## Track's Audio Conversion

Example of a track chain for audio conversion:

* User wants mono audio by specifying `channels=1`
* Input filter produces `float32/stereo`
* Output filter requires `int16` input

![](chain-aconv.svg)

1. `aconv` prepares output audio format by taking input format and applying user settings (`conf.oaudio.channels=1`).
2. Output filter (`aenc` or `apla`) requests audio conversion (`oaudio.conv_format.format=int16`).
3. `aconv` applies the conversion format specified by output filter.  The resulting conversion will be `float32/stereo => int16/mono`.  Adds `conv` filter to the chain.
4. `conv` performs the conversion and supplies data to output filter.

Playback with filtering (double converter):

```mermaid
sequenceDiagram
	participant dec
	participant auto-conv-f
	participant afilter
	participant auto-conv
	participant adev.play

	dec->>auto-conv-f: a.f=i24/48k/ni
	auto-conv-f->>adev.play: oa.f=f64/48k/i
	adev.play-->>auto-conv: oa.cf=i16/96k/i
	auto-conv-->>auto-conv-f:
	Note over auto-conv-f: convert
	auto-conv-f->>afilter: oa.f=f64/48k
	afilter->>auto-conv:
	Note over auto-conv: convert
	auto-conv->>adev.play: oa.f=i16/96k
```

f64 filter + i32 filter (x3 conversion):

```mermaid
flowchart LR
	dec -->|f32| auto-conv -->|f64| loudness --> auto-conv2 -->|i32| eq --> auto-conv3 -->|i16| adev
```


## Seeking

Case 1.  Seek position is initially set (e.g. with --seek=TIME).

```C
	           fmt            dec        ui
	=========================================
	S=N,Q=1 -> (Q&&S!=''):
	           seek(S),Q=0 -> dec()
	           *           <- *
	           (!Q)        -> skip(S) -> S=''
```

`S` - seek position.
`Q` - seek request flag.

Case 2.  Seek position is set in 'ui' module by user's command while the currently active filter is 'ui' itself or any previous filter.
Key factor: 'ui' can't update seek position `S` while it's still in use by previous filters.
Note: 'dec' may check `Q` (which means a new seek request is received) to interrupt the current decoding process.

```C
	file      fmt             dec        ui       aout
	==============================================================
	                                   s=N,Q=1 -> stop()
	... <-> ...         <-> ...
	                        (Q)     -> *
	        (Q&&S!=''): <------------- S=s
	        seek(S),Q=0 --> dec()
	        *           <-- *
	        (!Q)        --> skip(S) -> S=''    -> clear(),write()
```

Case 3.  Seek position is set in 'ui' module by user's command while the currently active filter is 'aout' or previous filters.
Key factor: 'aout' discards all current data (due to `Q`) and requests new data immediately.

```C
	fmt            dec        ui         aout               core
	============================================================
	                          s=N,Q=1 -> stop()          -> *
	(Q&&S!=''): <------------ S=s     <- (Q)             <- *
	seek(S),Q=0 -> dec()
	               skip(S) -> S=''    -> clear(),write()
```

Case 4.  Seeking on .cue tracks.  These tracks have `abs_seek` value set.
Key factor: 'fmt' and 'dec' know nothing about `abs_seek`;
 'cuehook' module updates current position and seek position values.

```C
	track    fmt              dec        cuehook    ui
	====================================================
	S+=AS -> seek(S),POS=S -> dec()
	                          skip(S) -> POS-=AS -> S=''
	         *             <------------ S+=AS   <- S=N
	         ...
```

`POS` - current audio position.
`AS` - audio offset for the current .cue track (`abs_seek`).


## .ogg chained stream reading

```C
ogg.wr        opus-meta      opus.dec
=======================================
...
* detects new stream
RST=1 -hdr->  ?RST
              *hdr
          ->  *tag    -hdr-> ?RST
              RST=0    <-    *skip
          ->  *data   -tag-> *skip
                     -data-> *decode
```

`RST` flag is set when a new logical stream is detected; it signifies that the next 2 packets are opus-info and vorbis-tags.


## .ogg write

Case 1.  Add packets normally with known audio position of every packet.
Note: `GEN_OPUS_TAG` flag is for mkv->ogg copying.

```C
	mkv.in              ogg.out                      file.out
	==============================================================
	GEN_OPUS_TAG=1
	POS='',PKT=.     -> cache=PKT //e.g. Opus hdr
	POS=n,PKT=.      -> write(cache,end=0,flush)  -> *
	                    GEN_OPUS_TAG:
	                    write("...",end=0,flush)  -> *
	*                <- cache=PKT                 <- *
	POS=n+1,PKT=.    -> write(cache,end=POS)
	*                <- cache=PKT
	           ...
	POS=.,PKT=.      -> write(cache,end=POS)      -> *
	*                <- cache=PKT                 <- *
	           ...
	POS=.,PKT=.,DONE -> write(cache,end=POS)
	                    write(PKT,end=TOTAL,last) -> *
```

Case 2.  Input is OGG with only end-position value of each page.

```C
	ogg.in         ogg.out        file.out
	=================================================================
	END=0,FLUSH -> write()     -> * //e.g. Opus hdr
	END=0,FLUSH -> write()     -> * //e.g. Opus tags
	END=-1      -> write()
	       ...
	END=.,FLUSH -> write()     -> *
	DONE        -> write(last) -> *
```


## .ogg(Opus) Notes

Example of a 2-second .ogg(Opus) file map:

	page #0  end-pos:0      packets:1   flags:2  size:47
	page #1  end-pos:0      packets:1   flags:0  size:1039
	page #2  end-pos:48000  packets:25  flags:0  size:22399
	page #3  end-pos:96000  packets:25  flags:0  size:22180
	page #4  end-pos:96312  packets:1   flags:4  size:990

`312` is an Opus preskip samples (the N of samples decoder must skip from the first frame):

	ogg-read: page #2  end-pos:48000  packets:25
	opus-decode: decoded 1920 samples @0
	tui: samples: @0(0ms) +1608 [1608]
	opus-decode: decoded 1920 samples @1920
	tui: samples: @1608(33ms) +1920 [3528]

When copying, the last OGG page is written with granule-pos value `+1`.
Example of the output file's map after `phiola co -copy -u 1`:

	page #0  end-pos:0      packets:1   flags:2  size:47
	page #1  end-pos:0      packets:1   flags:0  size:1039
	page #2  end-pos:48000  packets:25  flags:0  size:22399
	page #3  end-pos:48001  packets:1   flags:4  size:911


## .aac Notes

For HE and HEv2 profiles phiola can obtain sample rate & channels number only after the decoder reports these values (libFDKAAC parses SBR/PS info block that is 'buried' deep within AAC frame).
Example:

	aac-adts-read: passing frame #0  samples:1024 @0  size:19  aot:2 rate:22050 chan:1
	aac-decode:    decoded 2048 samples @0  aot:5 rate:44100 chan:2 br:3273
	aac-adts-read: passing frame #1  samples:1024 @1024  size:22  aot:2 rate:22050 chan:1
	aac-decode:    decoded 2048 samples @2048  aot:29 rate:44100 chan:2 br:3789


## Track Metadata

* There are 3 metadata sources: user, .cue, media file.
	User metadata may be set when converting or recording, and it has the highest priority (i.e. the values from .cue or media file are overwritten).
* Queue-agent filter combines all metadata into one array; UI reads it to display the info on currently playing track; while converting, media-writer filter copies the unique entries from it into output file.
* At any time UI thread may read or write the metadata associated with playlist rows.
	Normally, this metadata is updated by queue-agent filter in a worker thread when the file is being played back (or a new logical stream begins); for CUE entries the metadata *is not* updated.

```C
user:
q->conf.tconf.meta = ... <- e.g. `convert -m title=value`

	-> cue.read
	qe->meta = ...       <- e.g. `TITLE value`
	qe->meta_priority = 1

	-> q

		-> fmt.read:
		if (new stream)
			t->meta = ... <- e.g. `title=value` from .opus
			t->meta_changed = 1

		-> icy.read:
		if (new meta)
			t->meta = ...
			t->meta_changed = 1

			-> q.agent:
			if (qe->meta_priority)
				t->meta << qe->meta
			if (t->meta_changed && !qe->meta_priority)
				qe->meta = t->meta
				on_change('m')
			t->meta << q->conf.tconf.meta

				-> ui:
				if (t->meta_changed)
					read t->meta

					-> fmt.write
					output <- unique t->meta

ui: read qe->meta
```

## AF: Auto-Normalizer

Chain:

```mermaid
flowchart LR
	... --> loudness -->|LM=..., LG=...| an["auto-norm:<br/>pcm_gain()"] --> next["..."]
```

e.g. for Target=-14:

```
LoudnessG  LM   Gain
======================
-inf       -16  0     // LG is not yet ready
-inf       -12  -2

-8              -6
-14             0
-20             +6

< -10      -8   -6    // LM is way louder than LG
```


## Android Conversion

```mermaid
sequenceDiagram

	Queue.java->>JNI:
	Note over JNI: Prepare list
	JNI->>queue:
	Note over queue: Start conversion
	JNI-->>Queue.java:
	Note over Queue.java: Timer

	queue->>Workers:
	Workers->>queue: complete
	queue->>JNI: complete
	Queue.java->>JNI: status?
	JNI-->>Queue.java: in-progress/complete
```

## GUI Playlist Synchronization

Goals:
* Coalesce many 'add/remove' events into a single delayed full redraw.
* Ensure the UI is consistent after any possible list changes.

Use-cases:
* add+[add/rm/mod]
* rm+[add/rm/mod]
* update+[add/rm]

Currently, mod+mod and update+update events are coalesced too, but note:
* update+update coalesce is not required (not realistic use-case)
* mod+mod events are tricky on GTK3: if 2 out of 1000 rows are to be modified, we'd want to modify 2 rows via 2 separate events;
	if all rows are modified (e.g., after `List: Read Meta` command), we should redraw with a single slow operation.

The key difference between GTK3 tree-view and Win32 GUI list-view controls is that GTK3 doesn't provide the means for on-demand drawing of the rows that need to be displayed when the control is being displayed or scrolled.
On the other hand, Win32 list-view sends `LVN_GETDISPINFO` notification for each cell that it paints (`LVS_OWNERDATA` style must be set for that to work).
ffgui tries to emulate this behavior on GTK3 via `ffui_view_setdata()`, but the API limitation (lack of on-demand drawing events) is still intact: when coalescing several row-drawing events, the entire tree-view must be refilled, otherwise we'd need to track all changes for each row manually.
Therefore, for data-consistent coalescing:
* for GTK3 we need full refresh
* for Win32 it is enough to reset the total number of rows and refresh just the displayed area

Below are the problem examples on GTK3 and the solution.

Issue 1, mixed add+rm events can lead to empty rows (out-of-bounds index).

```mermaid
sequenceDiagram
	participant Core
	participant GUI

	Note over Core: Data: [row0 row1]
	Note over GUI: Painted: [row0 row1]

	Note over Core: Data: [row0 row1 row2]
	Core->>GUI: [add=2]

	Note over Core: Data: [row1 row2]
	Core->>GUI: [rm=0]
	Note over GUI: [add] Painted: [row0 row1 empty]
	Note over GUI: [rm] Painted: [row1 empty]
```

Issue 2, coalesced redraw events are unreliable if used without synchronization.

```mermaid
sequenceDiagram
	participant Core
	participant GUI

	Note over Core: Data: [row0]
	Note over GUI: Painted: [row0]

	Note over Core: Data: [row0 row1]
	Core->>GUI: [add=1]

	Note over Core: Data: [row0 row1 row2]
	Core->>GUI: timer[redraw=3]
	Note over GUI: [add] Painted: [row0 row1]

	Note over Core: Data: [row1 row2]
	Note over GUI: [redraw] Painted: [row1 row2 empty]
	Note left of Core: Core doesn't know GUI painted partial data.<br/>It sends 'rm' event instead of 'redraw'.
	Core->>GUI: rm=0
	Note over GUI: [rm] Painted: [row2 empty]
```

Solution: coalesced redraw events with data versioning.
Key notes:
* 'queue' module must increase playlist version `VER` *before* the data is changed.
* 'view-display' callback handler running in GUI thread reads `VER` at beginning and sets `VER_GUI` at finish.
	It is necessary for Core thread to see if the painted text is inconsistent.
* 'q-on-change' callback handler passes through the event to GUI if `VER` is ahead of `VER_GUI` by 1;
	sends a delayed full-redraw task otherwise.

```mermaid
sequenceDiagram
	participant Core
	participant GUI

	Note over Core: VER=0, Data: [row0]
	Note over GUI: VER_GUI=0, Painted: [row0]

	Note over Core: VER=1, Data: [row0 row1]
	Note over Core: VER-1==VER_GUI
	Core->>GUI: [add=1]

	Note over Core: VER=2, Data: [row0 row1 row2]
	Note over Core: VER-1!=VER_GUI
	Core->>GUI: timer[redraw=3]
	Note over GUI: CUR=VER [2]<br/>Painted: [row0 row1]<br/>VER_GUI=CUR [2]

	Note over Core: VER=3, Data: [row1 row2]
	Note over GUI: CUR=VER [3]<br/>Painted: [row1 row2 empty]<br/>VER_GUI=CUR [3]

	Note over Core: VER-1!=VER_GUI
	Core->>GUI: timer[redraw=2]
	Note over GUI: CUR=VER [3]<br/>Painted: [row1 row2]<br/>VER_GUI=CUR [3]

	Note over Core: VER=4, Data: [row2]
	Note over Core: VER-1==VER_GUI
	Core->>GUI: [rm=0]
```

Per-module view:

```mermaid
sequenceDiagram
	participant dr as dir-read
	participant queue
	participant Core
	participant GUI
	participant ffgui
	participant GTK

	Note over dr: [Main Thread]
	dr->>queue: (8 entries)
	queue->>GUI: onchange('a')
	GUI->>GTK: [view.setdata]
	queue->>GUI: onchange('a')
	Note over GUI: cmd=UPD
	GUI->>Core: [timer]
	queue->>GUI: onchange('a')...
	queue->>GUI: onchange('r')
	Note over Core: ...
	Core->>GUI:
	GUI->>GTK: [view.setdata]

	Note over GTK: [GUI Thread]
	GTK->>ffgui:
	Note over ffgui: view.setdata
	ffgui->>GUI:
	Note over GUI: display()
	GUI-->>queue: ref()
	GUI->>GTK: [text]
```


## Build

Global map for subcalls (`!`), includes (`+`), targets (`>`):

```
xbuild.sh ARGS=...
	podman
		! /netmill/3pt/Makefile
			+ config.mk
				+ /ffbase/conf.mk
			! openssl/Makefile
				> libssl.so
		! Makefile $ARGS
			+ /ffbase/conf.mk
			> *.so
				?! zstd/Makefile -C ... -f ... FFPACK=... OS=... COMPILER=...
					+ config.mk
						+ /ffbase/conf.mk
					> libzstd.so
				?! alib3/.../Makefile -C ... -f ... ALIB3=... OS=... COMPILER=...
					+ alib3/config.mk
						+ /ffbase/conf.mk
					> lib...-phi.so
				+ src/.../Makefile
			> strip-debug
				> *.debug <- *.so
			> app
				> phiola-2/
			> package
				> phiola...tar.zst
xbuild-android.sh ARGS=...
	podman
		! /netmill/3pt/Makefile
			+ config.mk
				+ /ffbase/conf.mk
				+ android/andk.mk
			! openssl/Makefile
				> libssl.so
		! android/Makefile $ARGS
			+ /ffbase/conf.mk
			+ android/andk.mk
			> libs
				> *.so
					?! zstd/Makefile ... SYS=...
						+ config.mk
							+ /ffbase/conf.mk
							+ andk.mk
						> libzstd.so
					?! alib3/.../Makefile ... SYS=...
						+ alib3/config.mk
							+ /ffbase/conf.mk
							+ android/andk.mk
						> lib...-phi.so
					+ src/.../Makefile
				*.debug <- *.so
				*.so -> lib*.so
			> apk
				gradle
```


## Benchmarks

### FDK-AAC

Test file: 44.1KHz/stereo/06:16

	phiola co i.flac -aac_q 5 -o q5.m4a -perf
	phiola co i.flac -aac_q 192 -o q192.m4a -perf
	phiola co q5.m4a -perf -o @stdout.wav >/dev/null
	phiola co q192.m4a -perf -o @stdout.wav >/dev/null

amd64

| Ver | Enc(q192) | Enc(q5)  | Dec(q5)  | Dec(q5) NL | Dec(q192) NL |
| --- | --- | --- | --- | --- | --- |
| 203 | 3.055     | 3.251    | 1.006    | 0.942      | 0.865        |
| 201 | 3.045     | 3.475    |          | 0.952      | 0.878        |
| 200 |           |          |          | 0.943      | 0.875        |
| 016 | 4.087     | 4.772    | 0.848(!) | 0.739      |              |
| 015 | 4.177     | 4.858    | 0.853    |            |              |
| 014 | 4.062     | 4.707    | 0.846    | 0.712(!)   |              |
| 013 | 4.049     | 4.713    |          | 0.718      |              |
| ffmpeg* | 5.726 |          |          | 0.461      | 0.447        |

* Encoder settings: `AACENC_AFTERBURNER=1`, `AACENC_SIGNALING_MODE=1`, `AACENC_TRANSMUX=TT_MP4_RAW`
* "NL" means "no limiter", i.e. `AAC_PCM_LIMITER_ENABLE=0`
* !!! **v203 decoder is `18%` slower than v016**
* v203 decoder is `27%` slower than v016 with "limiter" disabled and `200%` slower than ffmpeg
* v014 introduced "limiter" feature that slows down decoder by `18%`
* The ffmpeg results are for reference

arm64

| Ver | Enc(q192) | Enc(q5)  | Dec(q192) | Dec(q5)  |
| --- | --- | --- | --- | --- |
| 203 | 5.503     | 5.863    | 1.779     | 1.823    |
| 016 | 7.434     | 8.647    | 1.935     | 2.066    |
