// The keyboard's Android code keeps its own copy of the suite's intent names
// (insert/ZtApps.kt): it is also the Offline edition, built without Flutter and
// so without the core's Android plugin. These tests tie that copy to the
// core's one list, ZtIntents, so a name can never drift from what the other
// Zero-Trust apps answer.
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:zero_trust_core/zero_trust_core.dart';

const _ztApps =
    'android/app/src/main/java/dev/sagron/zerotrustkeyboard/insert/ZtApps.kt';

/// `const val NAME = "bz.zerotrust..."` in [source], by NAME.
Map<String, String> _suiteConstants(String source) => {
      for (final m in RegExp(r'const\s+val\s+(\w+)\s*=\s*"(bz\.zerotrust\.[^"]*)"')
          .allMatches(source))
        m[1]!: m[2]!,
    };

void main() {
  test('every suite name in ZtApps.kt is the core ZtIntents constant of that name', () {
    final names = _suiteConstants(File(_ztApps).readAsStringSync());
    // What the keyboard asks for today; a new one is added here and to the core.
    expect(
      names.keys.toSet(),
      {
        'ACTION_PICK_TEXT',
        'EXTRA_TEXT',
        'CATEGORY_ONE_TIME_CODE',
        'EXTRA_FOR_PACKAGE',
        'EXTRA_FOR_DOMAIN',
        'EXTRA_VALID_UNTIL',
        'CATEGORY_CARD',
        'EXTRA_CARD_FIELD',
      },
    );
    for (final MapEntry(:key, :value) in names.entries) {
      expect(value, ZtIntents.all[key], reason: '$key in ZtApps.kt');
    }
  });

  test('the Android code spells no suite name the core does not list', () {
    final known = ZtIntents.all.values.toSet();
    final spelled = RegExp(r'bz\.zerotrust\.[A-Za-z_.]*[A-Za-z_]');
    final unknown = <String>[];
    for (final file in Directory('android/app/src').listSync(recursive: true)) {
      if (file is! File) continue;
      final path = file.path;
      if (!(path.endsWith('.kt') || path.endsWith('.java') || path.endsWith('.xml'))) {
        continue;
      }
      for (final m in spelled.allMatches(file.readAsStringSync())) {
        final name = m[0]!;
        // bz.zerotrust.core is the core's Java package (named in comments),
        // not a name sent between apps.
        if (name.startsWith('bz.zerotrust.core.')) continue;
        if (!known.contains(name)) unknown.add('$path: $name');
      }
    }
    expect(unknown, isEmpty);
  });
}
