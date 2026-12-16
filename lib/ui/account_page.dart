import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:zero_trust_core/zero_trust_core.dart';

/// The optional Zero-Trust account, opened from the home page.
///
/// The shared account gate ([ZtAccountGate]) on a page of its own: signed
/// out, sign in or create an account; after a password-reset link from an
/// email, choose a new password; signed in but locked (cold start,
/// auto-lock), unlock with the account password or biometrics. A new
/// recovery key is always shown, and confirmed, before the vault opens.
/// Unlocked: the shared Zero-Trust settings.
///
/// The sign-in and unlock screens have a close button back to the home
/// page. A lock doesn't pop this page from inside the gate: the home page
/// closes it, as it pops to the first page whenever the vault locks.
///
/// The keyboard never waits on any of this: it types without an account and
/// while the app is locked.
class AccountPage extends ConsumerWidget {
  const AccountPage({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    return ZtAccountGate(
      // The keyboard works without an account; there is no "use without an
      // account" vault to offer.
      allowLocal: false,
      emailRedirectTo: ZtEmailLinks.confirmed,
      passwordResetRedirectTo: ZtEmailLinks.passwordResetFor('keyboard'),
      onClose: () => Navigator.of(context).maybePop(),
      popOnLock: false,
      home: (BuildContext context) => ZtSettingsPage(
        onSignedOut: () => Navigator.of(context).popUntil((r) => r.isFirst),
        privacyPolicyUrl: Uri.parse('https://zerotrust.bz/privacy'),
        termsUrl: Uri.parse('https://zerotrust.bz/terms'),
        supportUrl: Uri.parse('https://zerotrust.bz/support'),
      ),
    );
  }
}
