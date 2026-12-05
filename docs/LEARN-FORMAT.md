# Learn tab lesson format

One JSON file per lesson in `core/src/main/resources/learn/<id>.json`, an index file `index.json` (`{"lessons":["F1","F2",...]}`), parsed by `fm1.core.learn.LessonJson`. The Kotlin types in `core/.../learn/LearnModel.kt` are the schema.

## Scenes (the animated diagram)
A lesson has a timeline of scenes; each has `at` and `until` (seconds), a `kind`, a `caption` (the text shown with it), and `data`:
- `keyboard`: `{"from":48,"to":72,"highlight":[60,64],"labels":"letters|midi|none","bracket":[60,72]}`: a piano keyboard (MIDI note range), highlighted keys, optional octave bracket.
- `wave`: `{"shape":"sine|triangle|saw|square","cycles":3,"harmonics":false}`: one waveform drawn over time.
- `adsr`: `{"a":0.1,"d":0.2,"s":0.6,"r":0.4,"gate":0.8}`: envelope curve with the stages labelled; a moving marker follows the key press.
- `lfo`: `{"target":"filter|pitch|amp","rate":2.0,"depth":0.5}`: a slow wave moving a parameter.
- `beats`: `{"bpm":120,"signature":[4,4],"measures":2,"subdivision":4,"filled":[0,4,8,12]}`: a timeline of beats/measures/steps.
- `filter`: `{"type":"lowpass","cutoff":0.4,"resonance":0.3}`: a frequency-response curve.
- `text`: only a caption, large.

## Demos (played over MIDI)
`needs: "notes"` plays on any synth; `needs: "instrument"` moves a parameter that only some firmwares map (shown as animation only unless the firmware is known to support it). Event times are in beats at `tempoBpm`.

## Rules
Every lesson is 10 minutes at most; explanation text is short paragraphs; every fact has an entry in `sources`; a lesson must carry the same words as its checked draft (do not rewrite facts).
