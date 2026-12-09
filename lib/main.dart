import 'dart:typed_data';
import 'sync_settings.dart';
import 'workers.dart';
import 'kiosk_scan.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

void main() => runApp(const BioClock());

class BioClock extends StatelessWidget {
  const BioClock({super.key});
  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'BioClock',
    theme: ThemeData(
      useMaterial3: true,
      colorScheme: ColorScheme.fromSeed(
        seedColor: const Color(0xff166b5b),
        primary: const Color(0xff166b5b),
        surface: Colors.white,
      ),
      scaffoldBackgroundColor: const Color(0xfff4f7f6),
      appBarTheme: const AppBarTheme(
        backgroundColor: Color(0xff103f3a),
        foregroundColor: Colors.white,
        centerTitle: false,
      ),
      inputDecorationTheme: InputDecorationTheme(
        filled: true,
        fillColor: Colors.white,
        border: OutlineInputBorder(
          borderRadius: BorderRadius.circular(12),
          borderSide: const BorderSide(color: Color(0xffe3eae7)),
        ),
        contentPadding: const EdgeInsets.all(16),
      ),
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          minimumSize: const Size.fromHeight(54),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(12),
          ),
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          minimumSize: const Size.fromHeight(48),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(12),
          ),
        ),
      ),
      navigationBarTheme: const NavigationBarThemeData(
        backgroundColor: Colors.white,
        indicatorColor: Color(0xffd5ecc4),
      ),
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
    'Your workday starts here.',
    'Your people, organized.',
    'Enrol a new worker',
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
    final workers = await api.invokeListMethod<dynamic>('workers') ?? [];
    if (workers.any(
      (w) => (w['id'] as String).toLowerCase() == id.text.trim().toLowerCase(),
    )) {
      return 'This staff ID is already enrolled. View the Workers tab; edit details on the admin website.';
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
        content: SizedBox(
          width: MediaQuery.sizeOf(ctx).width >= 600 ? 460 : 280,
          child: Text(
            "${match['name']} · ${match['id']}",
            style: const TextStyle(fontSize: 24, height: 1.4),
          ),
        ),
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

  Widget panel(Widget child, {Color color = Colors.white}) => Container(
    padding: const EdgeInsets.all(24),
    decoration: BoxDecoration(
      color: color,
      border: Border.all(color: const Color(0xffe3eae7)),
      borderRadius: BorderRadius.circular(20),
    ),
    child: child,
  );

  Widget field(
    TextEditingController controller,
    String label,
    int limit, {
    String? hint,
  }) => Padding(
    padding: const EdgeInsets.only(bottom: 16),
    child: TextField(
      controller: controller,
      enabled: !busy,
      maxLength: limit,
      decoration: InputDecoration(
        labelText: label,
        hintText: hint,
        counterText: '',
      ),
    ),
  );

  Future<void> selectTab(int next) async {
    setState(() {
      tab = next;
      message = '';
    });
    if (next == 3) {
      await run(() async {
        history = await api.invokeListMethod<dynamic>('history') ?? [];
        return history.isEmpty ? 'No attendance recorded yet.' : '';
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final tablet = MediaQuery.sizeOf(context).width >= 600;
    return Scaffold(
      appBar: AppBar(
        title: const Row(
          children: [
            Text(
              'b·',
              style: TextStyle(
                color: Color(0xffd5ecc4),
                fontWeight: FontWeight.w800,
                fontSize: 32,
              ),
            ),
            SizedBox(width: 10),
            Text('BioClock', style: TextStyle(fontWeight: FontWeight.w700)),
          ],
        ),
        actions: [
          IconButton(
            tooltip: 'Admin connection',
            icon: const Icon(Icons.cloud_sync_outlined),
            onPressed: busy
                ? null
                : () => Navigator.of(context).push(
                    MaterialPageRoute<void>(
                      builder: (_) => const SyncSettings(),
                    ),
                  ),
          ),
        ],
      ),
      bottomNavigationBar: tablet
          ? null
          : NavigationBar(
              selectedIndex: tab,
              onDestinationSelected: busy ? null : selectTab,
              destinations: const [
                NavigationDestination(
                  icon: Icon(Icons.schedule_outlined),
                  selectedIcon: Icon(Icons.schedule),
                  label: 'Clock',
                ),
                NavigationDestination(
                  icon: Icon(Icons.people_outline),
                  selectedIcon: Icon(Icons.people),
                  label: 'Workers',
                ),
                NavigationDestination(
                  icon: Icon(Icons.person_add_alt_outlined),
                  selectedIcon: Icon(Icons.person_add_alt_1),
                  label: 'Enrol',
                ),
                NavigationDestination(
                  icon: Icon(Icons.history),
                  label: 'History',
                ),
              ],
            ),
      body: Row(
        children: [
          if (tablet)
            LayoutBuilder(
              builder: (context, constraints) => SingleChildScrollView(
                child: SizedBox(
                  height: constraints.maxHeight < 400
                      ? 400
                      : constraints.maxHeight,
                  child: NavigationRail(
                    extended: MediaQuery.sizeOf(context).width >= 1100,
                    labelType: MediaQuery.sizeOf(context).width >= 1100
                        ? NavigationRailLabelType.none
                        : NavigationRailLabelType.all,
                    backgroundColor: const Color(0xffe9f1eb),
                    indicatorColor: const Color(0xffd5ecc4),
                    selectedIndex: tab,
                    onDestinationSelected: busy ? null : selectTab,
                    destinations: const [
                      NavigationRailDestination(
                        icon: Icon(Icons.schedule),
                        label: Text('Clock'),
                      ),
                      NavigationRailDestination(
                        icon: Icon(Icons.people_outline),
                        label: Text('Workers'),
                      ),
                      NavigationRailDestination(
                        icon: Icon(Icons.person_add_alt),
                        label: Text('Enrol'),
                      ),
                      NavigationRailDestination(
                        icon: Icon(Icons.history),
                        label: Text('History'),
                      ),
                    ],
                  ),
                ),
              ),
            ),
          Expanded(child: content(tablet)),
        ],
      ),
    );
  }

  Widget content(bool tablet) => SafeArea(
    child: Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 1280),
        child: Padding(
          padding: EdgeInsets.fromLTRB(
            tablet ? 32 : 20,
            24,
            tablet ? 32 : 20,
            12,
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Text(
                'BIOCLOCK / SHARED KIOSK',
                style: TextStyle(
                  fontSize: 11,
                  letterSpacing: 1.6,
                  fontWeight: FontWeight.w700,
                  color: Color(0xff527164),
                ),
              ),
              const SizedBox(height: 8),
              Text(
                titles[tab],
                style: TextStyle(
                  fontSize: tablet ? 36 : 28,
                  height: 1.15,
                  fontWeight: FontWeight.w800,
                  color: Color(0xff143e36),
                ),
              ),
              const SizedBox(height: 16),
              if (busy) const LinearProgressIndicator(),
              if (message.isNotEmpty)
                Padding(
                  padding: const EdgeInsets.only(bottom: 12),
                  child: Semantics(
                    liveRegion: true,
                    child: Container(
                      padding: const EdgeInsets.all(14),
                      decoration: BoxDecoration(
                        color: const Color(0xffe9f1eb),
                        borderRadius: BorderRadius.circular(12),
                      ),
                      child: Text(message),
                    ),
                  ),
                ),
              Expanded(
                child: tab == 1
                    ? const WorkerDirectory()
                    : ListView(
                        children: [
                          if (tab == 0)
                            KioskScanPanel(
                              tablet: tablet,
                              onScan: busy ? null : () => run(clock),
                            ),
                          if (tab == 2)
                            panel(
                              Column(
                                crossAxisAlignment: CrossAxisAlignment.stretch,
                                children: [
                                  const Text(
                                    'NEW WORKER',
                                    style: TextStyle(
                                      letterSpacing: 1.5,
                                      color: Color(0xff527164),
                                      fontWeight: FontWeight.w700,
                                      fontSize: 12,
                                    ),
                                  ),
                                  const SizedBox(height: 8),
                                  const Text(
                                    'Create their profile, then capture three face samples.',
                                    style: TextStyle(fontSize: 16, height: 1.5),
                                  ),
                                  const SizedBox(height: 24),
                                  LayoutBuilder(
                                    builder: (context, constraints) {
                                      final fields = [
                                        field(
                                          id,
                                          'Staff ID',
                                          100,
                                          hint: 'e.g. BC-001',
                                        ),
                                        field(name, 'Full name', 160),
                                        field(
                                          department,
                                          'Department',
                                          100,
                                          hint: 'e.g. Operations',
                                        ),
                                        field(
                                          location,
                                          'Assigned location',
                                          100,
                                          hint: 'e.g. Main office',
                                        ),
                                      ];
                                      if (constraints.maxWidth < 760) {
                                        return Column(children: fields);
                                      }
                                      return Column(
                                        children: [
                                          Row(
                                            crossAxisAlignment:
                                                CrossAxisAlignment.start,
                                            children: [
                                              Expanded(child: fields[0]),
                                              const SizedBox(width: 20),
                                              Expanded(child: fields[1]),
                                            ],
                                          ),
                                          Row(
                                            crossAxisAlignment:
                                                CrossAxisAlignment.start,
                                            children: [
                                              Expanded(child: fields[2]),
                                              const SizedBox(width: 20),
                                              Expanded(child: fields[3]),
                                            ],
                                          ),
                                        ],
                                      );
                                    },
                                  ),
                                  const Text(
                                    'Use the same staff ID on every kiosk. Assigned location is the worker’s workplace; attendance records the location of the kiosk used.',
                                    style: TextStyle(
                                      color: Color(0xff527164),
                                      height: 1.5,
                                    ),
                                  ),
                                  const SizedBox(height: 24),
                                  FilledButton.icon(
                                    onPressed: busy ? null : () => run(enrol),
                                    icon: const Icon(Icons.face),
                                    label: const Text('Start enrolment'),
                                  ),
                                  const SizedBox(height: 12),
                                  const Text(
                                    'Existing workers are listed under Workers. Only a signed-in administrator can edit their details on the website.',
                                    style: TextStyle(height: 1.5),
                                  ),
                                ],
                              ),
                            ),
                          if (tab == 3)
                            ...history.map((entry) {
                              final end = entry['departure'] as int?;
                              return Padding(
                                padding: const EdgeInsets.only(bottom: 12),
                                child: panel(
                                  Column(
                                    crossAxisAlignment:
                                        CrossAxisAlignment.start,
                                    children: [
                                      Text(
                                        "${entry['name']} · ${entry['id']}",
                                        style: const TextStyle(
                                          fontSize: 17,
                                          fontWeight: FontWeight.w700,
                                        ),
                                      ),
                                      const SizedBox(height: 12),
                                      Text(
                                        "In · ${time(entry['arrival'])}\n${end == null ? 'Currently clocked in' : 'Out · ${time(end)}'}",
                                        style: const TextStyle(height: 1.7),
                                      ),
                                    ],
                                  ),
                                ),
                              );
                            }),
                        ],
                      ),
              ),
            ],
          ),
        ),
      ),
    ),
  );
}
