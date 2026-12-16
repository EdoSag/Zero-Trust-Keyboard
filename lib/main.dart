import 'package:flutter/material.dart';
import 'package:flutter_dotenv/flutter_dotenv.dart';
import 'package:zero_trust_core/zero_trust_core.dart';

import 'app/keyboard_config.dart';
import 'app/word_list_credits.dart';
import 'l10n/l10n.dart';
import 'ui/home_page.dart';

/// The ZT app around the keyboard (full edition). The keyboard itself is a
/// native Android service and runs without this app being open, without an
/// account and without the network.
///
/// Startup ([ztRunApp]): word-list credits and `.env`, then the language
/// picked in the app (from the first frame), the account server, and the
/// links in account emails ([ZtEmailLinks]) before the first screen.
Future<void> main() => ztRunApp(
  config: keyboardAppConfig,
  beforeStart: () async {
    registerWordListCredits();
    await dotenv.load(fileName: '.env');
  },
  server: () => ZtServer.fromEnv(dotenv.env),
  app: const ZeroTrustKeyboardApp(),
);

class ZeroTrustKeyboardApp extends StatelessWidget {
  const ZeroTrustKeyboardApp({super.key, this.home = const HomePage()});

  final Widget home;

  @override
  Widget build(BuildContext context) {
    // Touches anywhere count as activity for auto-lock (ZtAppFrame).
    return ZtAppFrame(
      // On-device task switcher label; the store name is Zero-Trust Keyboard.
      title: 'ZT Keyboard',
      localizationsDelegates: const [AppL10n.delegate],
      home: home,
    );
  }
}
