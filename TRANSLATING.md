# Translating Aeri

Thanks for helping! This is the Android app's own text: its buttons, menus, settings and notices. New languages are welcome, and so are fixes to existing ones.

## How to translate

English is in `app/src/main/res/values/` and `player/src/main/res/values/`, in the files named `strings*.xml`.

1. Next to each `values` folder, make one for your language, such as `values-de`. If it's already there, open it.
2. Copy the English `strings*.xml` files into it, keeping their names. Copy no other files.
3. Translate the text between the tags, and keep only the entries you translated. English left in your files counts as translated, which hides what is still missing.
4. Open a pull request. One file at a time is fine.

The app finds the new folders by itself. There is nothing else to edit, so leave the English files, the build files and the README alone, and keep to one language per pull request.

No Git is needed. Fork the repository on GitHub, open `app/src/main/res` in your fork, choose **Add file › Create new file**, and type a name such as `values-de/strings.xml`. Paste in the English file, translate it, commit, then open a pull request from your fork.

## Naming the folder

It's `values-` and your language's two or three letter code: `values-fr`, `values-tr`. Add `-r` and a country only when the language differs by country. Some that are easy to get wrong:

| Language | Folder |
| --- | --- |
| Portuguese (Brazil) | `values-pt-rBR` |
| Portuguese (Portugal) | `values-pt-rPT` |
| Chinese, Simplified | `values-zh-rCN` |
| Chinese, Traditional | `values-zh-rTW` |
| Serbian, Latin script | `values-b+sr+Latn` |
| Indonesian | `values-in`, not `values-id` |
| Hebrew | `values-iw`, not `values-he` |

Android still uses the old codes for these two, so `values-id` and `values-he` would be ignored.

## What the files look like

```xml
<!-- %1$s is the name of what is playing. -->
<string name="playing_from_name">Playing from %1$s</string>
<string name="error_offline">You\'re offline. Check your connection and try again.</string>

<plurals name="sleep_minutes">
    <item quantity="one">%1$d minute</item>
    <item quantity="other">%1$d minutes</item>
</plurals>
```

- Lines in `<!-- -->` are notes for you; they don't need translating.
- Leave each `name`, and every tag, as it is.
- `%s`, `%d`, `%1$s`, `%2$d` and the like are filled in by the app. Keep them; you can move them anywhere in the sentence. `%%` shows a percent sign.
- Write an apostrophe as `\'` and a quote mark as `\"`. Write `&` as `&amp;` and `<` as `&lt;`.
- Delete any entry marked `translatable="false"`.
- `<plurals>` change the wording with the number. Include every form your language uses: Japanese needs only `other`; Russian needs `one`, `few`, `many` and `other`; Arabic needs all six, with `zero` and `two`. The list of missing entries below names yours at the top.
- A form can leave the number out only if it stands for a single number. In French, `one` is used for 0 as well as 1, so it keeps the number.
- Anything you haven't translated yet shows in English, so a partly done language still works.

## Catching up an existing translation

The app gains text all the time, so a finished language falls behind. With [Node](https://nodejs.org) 22 or later, run this in the repository's folder, with your language's code:

```
node .github/scripts/translations.cjs pt-BR
```

Each missing entry is shown in English under the file it belongs in, ready to paste before `</resources>` and translate. Without a language, the command shows how much of the app every language covers. That table is also in the summary of each [Tests run](https://github.com/grapedjuice/aeri-mobile/actions/workflows/tests.yml) on GitHub.

To check your files before opening a pull request:

```
node .github/scripts/translations.cjs --check
```

Neither command notices English text that was reworded after you translated it. To see what was added or reworded since a date, such as when you last worked on your language:

```
git log -p --since=2026-12-01 -- app/src/main/res/values player/src/main/res/values
```

Lines starting with `-` are the old text, and lines starting with `+` the new.

## Tips

- Keep it short. Buttons and row titles have limited room.
- `strings_settings_search.xml` holds words for Settings' search. They are never shown, and can be done last.
- Use the words other apps on your phone use for things like "queue", "playlist" and "shuffle".
- If [Aeri for desktop](https://github.com/grapedjuice/aeri) already has your language in its `locales/` folder, use the same wording.
- A machine translation needs a native speaker to read it before you send it.
- Song titles, artist names and YouTube Music's shelves ("Quick picks") come from YouTube Music, not the app, so you won't find them here.

## Trying your translation (optional)

This needs JDK 21, the Android SDK and the NDK; see [Building from source](README.md#building-from-source).

```
./gradlew assembleDebug
```

The APK is in `app/build/outputs/apk/debug/`. It can't install over the released app, which is signed with a different key, so use another phone or an emulator if you can. Uninstalling the released app to make room also removes its downloads and settings. A backup from **Settings › Backup** brings your settings back, but not your downloads.

On Android 13 or later, pick your language in **Settings › Filters and language › App language**, where each one shows how much is translated. On older versions, set the phone's language.
