import 'dart:typed_data';
import 'sync_settings.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

void main() => runApp(const BioClock());

class BioClock extends StatelessWidget {
  const BioClock({super.key});
  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'BioClock',
    theme: ThemeData(
      colorSchemeSeed: const Color(0xff155c58),
      useMaterial3: true,
    ),
    home: const Attendance(),
  );
}

class Attendance extends StatefulWidget {
  const Attendance({super.key});
  @override
  State<Attendance> createState() => _AttendanceState();
}

class _AttendanceState extends State<Attendance> {
  static const api = MethodChannel('bioclock/attendance');
  final id = TextEditingController();
  final name = TextEditingController();
  final department = TextEditingController();
  final location = TextEditingController();
  int tab = 0;
  bool busy = false;
  String message = '';
  List<dynamic> history = [];
  static const titles = [
    'Staff attendance',
    'Staff enrolment',
    'Attendance history',
  ];

  @override
  void dispose() {
    id.dispose();
    name.dispose();
    department.dispose();
    location.dispose();
    super.dispose();
  }

  Future<void> run(Future<String> Function() action) async {
    if (busy) return;
    setState(() {
      busy = true;
      message = '';
    });
    try {
      final feedback = await action();
      if (mounted) setState(() => message = feedback);
    } on PlatformException catch (e) {
      if (mounted) {
        setState(
          () => message = e.message ?? 'Could not complete the request.',
        );
      }
    } on MissingPluginException {
      if (mounted) {
        setState(() => message = 'Face attendance is available on Android.');
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<Float32List?> capture(String prompt) =>
      api.invokeMethod<Float32List>('capture', {'prompt': prompt});

  Future<String> enrol() async {
    if (name.text.trim().isEmpty || id.text.trim().isEmpty) {
      return 'Enter a staff ID and full name.';
    }
    if (department.text.trim().isEmpty || location.text.trim().isEmpty) {
      return 'Enter a department and assigned location.';
    }
    final samples = <Float32List>[];
    for (final prompt in [
      'Look straight ahead.',
      'Turn slightly to your left.',
      'Turn slightly to your right.',
    ]) {
      final sample = await capture(
        'Sample ${samples.length + 1} of 3 · $prompt',
      );
      if (sample == null) return 'Enrolment cancelled.';
      samples.add(sample);
    }
    await api.invokeMethod<void>('enrol', {
      'id': id.text.trim(),
      'name': name.text.trim(),
      'department': department.text.trim(),
      'location': location.text.trim(),
      'samples': samples,
    });
    final enrolled = name.text.trim();
    if (mounted) {
      id.clear();
      name.clear();
      department.clear();
      location.clear();
      setState(() => tab = 0);
    }
    return '$enrolled is enrolled.';
  }

  Future<String> completeDetails() async {
    if (id.text.trim().isEmpty ||
        name.text.trim().isEmpty ||
        department.text.trim().isEmpty ||
        location.text.trim().isEmpty) {
      return 'Enter staff ID, full name, department and assigned location.';
    }
    await api.invokeMethod<void>('completeWorkerDetails', {
      'id': id.text.trim(),
      'name': name.text.trim(),
      'department': department.text.trim(),
      'location': location.text.trim(),
    });
    return 'Worker details saved and queued for sync. Existing face enrolment is unchanged.';
  }

  Future<String> clock() async {
    final sample = await capture(
      'Look towards the camera and capture your face.',
    );
    if (sample == null) return 'Scan cancelled.';
    final match = (await api.invokeMapMethod<String, dynamic>('recognise', {
      'sample': sample,
    }))!;
    if (!mounted) return '';
    final action = match['visit'] == null ? 'Clock in' : 'Clock out';
    final yes = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('$action now?'),
        content: Text("${match['name']} · ${match['id']}"),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: Text(action),
          ),
        ],
      ),
    );
    if (yes != true) return 'Attendance cancelled.';
    await api.invokeMethod<void>('record', {
      'id': match['id'],
      'visit': match['visit'],
    });
    return "${match['name']} clocked ${match['visit'] == null ? 'in' : 'out'}.";
  }

  String time(int ms) {
    final value = DateTime.fromMillisecondsSinceEpoch(ms);
    final local = MaterialLocalizations.of(context);
    return '${local.formatMediumDate(value)} · ${local.formatTimeOfDay(TimeOfDay.fromDateTime(value))}';
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(
      title: const Text('BioClock'),
      actions: [
        IconButton(
          tooltip: 'Admin connection',
          icon: const Icon(Icons.cloud_sync_outlined),
          onPressed: busy
              ? null
              : () => Navigator.of(context).push(
                  MaterialPageRoute<void>(builder: (_) => const SyncSettings()),
                ),
        ),
      ],
    ),
    bottomNavigationBar: NavigationBar(
      selectedIndex: tab,
      onDestinationSelected: busy
          ? null
          : (next) {
              setState(() {
                tab = next;
                message = '';
              });
              if (next == 2) {
                run(() async {
                  history =
                      await api.invokeListMethod<dynamic>('history') ?? [];
                  return history.isEmpty ? 'No attendance recorded yet.' : '';
                });
              }
            },
      destinations: const [
        NavigationDestination(icon: Icon(Icons.schedule), label: 'Clock'),
        NavigationDestination(icon: Icon(Icons.person_add_alt), label: 'Enrol'),
        NavigationDestination(icon: Icon(Icons.history), label: 'History'),
      ],
    ),
    body: SafeArea(
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(
              titles[tab],
              style: Theme.of(context).textTheme.headlineMedium,
            ),
            if (busy) const LinearProgressIndicator(),
            if (message.isNotEmpty)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 12),
                child: Text(message),
              ),
            const SizedBox(height: 16),
            if (tab == 2)
              Expanded(
                child: ListView.builder(
                  itemCount: history.length,
                  itemBuilder: (ctx, i) {
                    final entry = history[i];
                    final end = entry['departure'] as int?;
                    return Card(
                      child: ListTile(
                        title: Text("${entry['name']} · ${entry['id']}"),
                        subtitle: Text(
                          "In · ${time(entry['arrival'])}\n${end == null ? 'Currently clocked in' : 'Out · ${time(end)}'}",
                        ),
                      ),
                    );
                  },
                ),
              )
            else
              Expanded(
                child: ListView(
                  children: tab == 0
                      ? [
                          FilledButton.icon(
                            onPressed: busy ? null : () => run(clock),
                            icon: const Icon(Icons.face),
                            label: const Text('Scan my face'),
                          ),
                        ]
                      : [
                          TextField(
                            controller: id,
                            maxLength: 100,
                            enabled: !busy,
                            decoration: const InputDecoration(
                              labelText: 'Staff ID',
                            ),
                          ),
                          TextField(
                            controller: name,
                            maxLength: 160,
                            enabled: !busy,
                            decoration: const InputDecoration(
                              labelText: 'Full name',
                            ),
                          ),
                          TextField(
                            controller: department,
                            enabled: !busy,
                            maxLength: 100,
                            decoration: const InputDecoration(
                              labelText: 'Department',
                              hintText: 'e.g. Operations',
                            ),
                          ),
                          TextField(
                            controller: location,
                            enabled: !busy,
                            maxLength: 100,
                            decoration: const InputDecoration(
                              labelText: 'Assigned location',
                              hintText: 'e.g. Main office',
                              helperText:
                                  'The workplace this worker is assigned to.',
                            ),
                          ),
                          const SizedBox(height: 16),
                          const Text(
                            'Capture three views of your face using the front camera. Your templates stay on this device.',
                          ),
                          const SizedBox(height: 12),
                          FilledButton(
                            onPressed: busy ? null : () => run(enrol),
                            child: const Text('Start enrolment'),
                          ),
                          const SizedBox(height: 12),
                          OutlinedButton(
                            onPressed: busy ? null : () => run(completeDetails),
                            child: const Text(
                              'Complete existing worker details',
                            ),
                          ),
                          const Text(
                            'Already enrolled? Enter the same staff ID and full name, then complete the missing department and location without scanning again.',
                          ),
                        ],
                ),
              ),
          ],
        ),
      ),
    ),
  );
}
