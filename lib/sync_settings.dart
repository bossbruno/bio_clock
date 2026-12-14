import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

class SyncSettings extends StatefulWidget {
  const SyncSettings({super.key});
  @override
  State<SyncSettings> createState() => _SyncSettingsState();
}

class _SyncSettingsState extends State<SyncSettings> {
  static const api = MethodChannel('bioclock/attendance');
  final code = TextEditingController();
  Map<String, dynamic> status = {};
  Timer? timer;
  bool busy = false;
  String error = '';
  @override
  void initState() {
    super.initState();
    refresh();
    timer = Timer.periodic(const Duration(seconds: 3), (_) => refresh());
  }

  Future<void> refresh() async {
    try {
      final next = await api.invokeMapMethod<String, dynamic>('syncStatus');
      if (mounted) setState(() => status = next ?? {});
    } on PlatformException catch (e) {
      if (mounted) {
        setState(() => error = e.message ?? 'Could not read sync status.');
      }
    } on MissingPluginException {
      if (mounted) {
        setState(() => error = 'Kiosk sync is available on Android.');
      }
    }
  }

  Future<void> action(String method) async {
    setState(() {
      busy = true;
      error = '';
    });
    try {
      await api.invokeMethod<void>(
        method,
        method == 'configureSync' ? {'bundle': code.text.trim()} : null,
      );
      code.clear();
      await refresh();
      if (mounted && method == 'syncNow') {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text('Sync requested. The status below shows the result.'),
          ),
        );
      }
    } on PlatformException catch (e) {
      if (mounted) {
        setState(() => error = e.message ?? 'Could not update connection.');
      }
    } on MissingPluginException {
      if (mounted) {
        setState(() => error = 'Kiosk sync is available on Android.');
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  void dispose() {
    timer?.cancel();
    code.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('Admin connection')),
    body: ListView(
      padding: const EdgeInsets.all(24),
      children: [
        Text(
          status['connected'] == true
              ? 'Connected to admin website'
              : 'Connect this kiosk',
          style: Theme.of(context).textTheme.headlineSmall,
        ),
        const SizedBox(height: 16),
        if (status['connected'] == true) ...[
          Text('${status['device']} · ${status['location']}'),
          const SizedBox(height: 12),
        ],
        Text(
          'Daily auto clock-out: ${((status['autoClockOutMinute'] as int? ?? 0) ~/ 60).toString().padLeft(2, '0')}:${((status['autoClockOutMinute'] as int? ?? 0) % 60).toString().padLeft(2, '0')} Ghana time',
        ),
        const Text(
          'Set on the admin website. Applies to new clock-ins; this tablet keeps the last synced setting offline.',
        ),
        const SizedBox(height: 12),
        Text('${status['pending'] ?? 0} updates waiting to upload'),
        const SizedBox(height: 12),
        Text(status['message'] as String? ?? 'Loading connection status…'),
        if ((status['lastSuccess'] as int? ?? 0) > 0)
          Text(
            'Last successful sync: ${DateTime.fromMillisecondsSinceEpoch(status['lastSuccess'] as int).toLocal()}',
            style: Theme.of(context).textTheme.bodySmall,
          ),
        if (status['running'] == true || busy) const LinearProgressIndicator(),
        if (error.isNotEmpty)
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 12),
            child: Text(
              error,
              style: TextStyle(color: Theme.of(context).colorScheme.error),
            ),
          ),
        const SizedBox(height: 24),
        if (status['connected'] != true) ...[
          const Text(
            'On the admin website, open Locations & devices and register this kiosk. Paste its connection code below. Keep the code private.',
          ),
          const SizedBox(height: 16),
          TextField(
            controller: code,
            obscureText: true,
            autocorrect: false,
            enableSuggestions: false,
            decoration: const InputDecoration(
              labelText: 'Connection code',
              border: OutlineInputBorder(),
            ),
          ),
          const SizedBox(height: 12),
          FilledButton(
            onPressed: busy ? null : () => action('configureSync'),
            child: const Text('Connect kiosk'),
          ),
        ] else
          FilledButton(
            onPressed: busy || status['running'] == true
                ? null
                : () => action('syncNow'),
            child: const Text('Sync now'),
          ),
        const SizedBox(height: 24),
        const Text(
          'Clock-in and clock-out are always saved on this phone first. Upload retries when the app opens, after confirmation, and every minute while the kiosk is open. Face images and face templates are never uploaded.',
        ),
        const SizedBox(height: 12),
        const Text(
          'New enrolments and confirmed attendance are queued for upload. Previous completed history remains on this phone. Use the same worker ID, name, department and assigned location on every device.',
        ),
      ],
    ),
  );
}
