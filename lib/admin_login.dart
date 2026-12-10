import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

/// Credentials are verified and stored only by Android, never in Dart preferences.
class AdminLogin extends StatefulWidget {
  const AdminLogin({super.key});
  @override
  State<AdminLogin> createState() => _AdminLoginState();
}

class _AdminLoginState extends State<AdminLogin> {
  static const api = MethodChannel('bioclock/attendance');
  final username = TextEditingController();
  final password = TextEditingController();
  final confirmation = TextEditingController();
  bool? configured;
  bool busy = false;
  String error = '';

  @override
  void initState() {
    super.initState();
    load();
  }

  Future<void> load() async {
    try {
      final status = await api.invokeMapMethod<String, dynamic>('adminStatus');
      if (mounted) setState(() => configured = status?['configured'] == true);
    } catch (_) {
      if (mounted) {
        setState(
          () => error = 'Admin access is available on the Android kiosk.',
        );
      }
    }
  }

  Future<void> submit() async {
    if (busy || configured == null) return;
    if (configured == false &&
        (password.text.length < 12 ||
            password.text != confirmation.text ||
            username.text.trim().length < 3)) {
      setState(
        () => error =
            'Use a name of at least 3 characters and matching passwords of at least 12 characters.',
      );
      return;
    }
    setState(() {
      busy = true;
      error = '';
    });
    try {
      await api.invokeMethod<void>(configured! ? 'adminLogin' : 'adminSetup', {
        'username': username.text.trim(),
        'password': password.text,
      });
      if (mounted) Navigator.pop(context, true);
    } on PlatformException catch (e) {
      if (mounted) setState(() => error = e.message ?? 'Unable to sign in.');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  void dispose() {
    username.dispose();
    password.dispose();
    confirmation.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(
      title: Text(configured == false ? 'Set up kiosk admin' : 'Admin sign in'),
    ),
    body: Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 560),
        child: ListView(
          shrinkWrap: true,
          padding: const EdgeInsets.all(24),
          children: [
            const Icon(Icons.admin_panel_settings_outlined, size: 48),
            const SizedBox(height: 16),
            Text(
              configured == false
                  ? 'Create this tablet’s admin account before staff use it. Save these credentials securely. They are separate from your website login.'
                  : 'Use this tablet’s admin name and password. No internet connection is needed.',
            ),
            const SizedBox(height: 24),
            TextField(
              controller: username,
              enabled: !busy,
              maxLength: 80,
              autocorrect: false,
              decoration: const InputDecoration(labelText: 'Admin name'),
            ),
            const SizedBox(height: 12),
            TextField(
              controller: password,
              enabled: !busy,
              maxLength: 128,
              obscureText: true,
              enableSuggestions: false,
              autocorrect: false,
              decoration: const InputDecoration(labelText: 'Password'),
            ),
            if (configured == false) ...[
              const SizedBox(height: 12),
              TextField(
                controller: confirmation,
                enabled: !busy,
                maxLength: 128,
                obscureText: true,
                enableSuggestions: false,
                autocorrect: false,
                decoration: const InputDecoration(
                  labelText: 'Confirm password',
                ),
              ),
            ],
            if (error.isNotEmpty)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 12),
                child: Text(error, semanticsLabel: error),
              ),
            if (busy) const LinearProgressIndicator(),
            const SizedBox(height: 16),
            FilledButton(
              onPressed: busy || configured == null ? null : submit,
              child: Text(
                configured == false ? 'Create admin account' : 'Unlock',
              ),
            ),
            const SizedBox(height: 12),
            const Text(
              'Admin access locks after five minutes or when you finish. Worker edits and reports stay on the website.',
            ),
          ],
        ),
      ),
    ),
  );
}
