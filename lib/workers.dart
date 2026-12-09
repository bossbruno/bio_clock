import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

/// This screen intentionally has no profile mutation channel or local edit form.
class WorkerDirectory extends StatefulWidget {
  const WorkerDirectory({super.key});
  @override
  State<WorkerDirectory> createState() => _WorkerDirectoryState();
}

class _WorkerDirectoryState extends State<WorkerDirectory> {
  static const api = MethodChannel('bioclock/attendance');
  List<dynamic> workers = [];
  String query = '';
  String error = '';
  bool loading = true;
  @override
  void initState() {
    super.initState();
    refresh();
  }

  Future<void> refresh() async {
    setState(() {
      loading = true;
      error = '';
    });
    try {
      final result = await api.invokeListMethod<dynamic>('workers') ?? [];
      if (mounted) setState(() => workers = result);
    } on PlatformException catch (e) {
      if (mounted) {
        setState(() => error = e.message ?? 'Could not load workers.');
      }
    } on MissingPluginException {
      if (mounted) {
        setState(() => error = 'The worker directory is available on Android.');
      }
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  String detail(dynamic value) =>
      value is String && value.isNotEmpty ? value : 'Not supplied';
  @override
  Widget build(BuildContext context) {
    final filtered = workers
        .where(
          (w) => '${w['name']} ${w['id']} ${w['department']} ${w['location']}'
              .toLowerCase()
              .contains(query.toLowerCase()),
        )
        .toList();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const Text(
          'Enrolled on this device. Profile edits are managed securely on the admin website.',
          style: TextStyle(height: 1.5, color: Color(0xff527164)),
        ),
        const SizedBox(height: 16),
        TextField(
          onChanged: (value) => setState(() => query = value),
          decoration: const InputDecoration(
            labelText: 'Search workers',
            hintText: 'Name, ID, department or location',
            prefixIcon: Icon(Icons.search),
          ),
        ),
        Row(
          children: [
            Expanded(
              child: Text(
                '${workers.length} enrolled workers',
                style: const TextStyle(fontWeight: FontWeight.w600),
              ),
            ),
            IconButton(
              onPressed: loading ? null : refresh,
              tooltip: 'Refresh workers',
              icon: const Icon(Icons.refresh),
            ),
          ],
        ),
        if (loading) const LinearProgressIndicator(),
        if (error.isNotEmpty)
          Padding(padding: const EdgeInsets.all(12), child: Text(error)),
        Expanded(
          child: RefreshIndicator(
            onRefresh: refresh,
            child: ListView(
              physics: const AlwaysScrollableScrollPhysics(),
              children: [
                if (!loading && filtered.isEmpty)
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 40),
                    child: Column(
                      children: [
                        const Icon(
                          Icons.people_outline,
                          size: 48,
                          color: Color(0xff527164),
                        ),
                        const SizedBox(height: 12),
                        Text(
                          workers.isEmpty
                              ? 'No workers enrolled yet'
                              : 'No matching workers',
                          style: const TextStyle(
                            fontSize: 20,
                            fontWeight: FontWeight.w700,
                          ),
                        ),
                        const SizedBox(height: 8),
                        Text(
                          workers.isEmpty
                              ? 'Open Enrol to add a new worker.'
                              : 'Try a different name or staff ID.',
                        ),
                      ],
                    ),
                  ),
                LayoutBuilder(
                  builder: (context, constraints) => Wrap(
                    spacing: 16,
                    children: filtered
                        .map(
                          (w) => SizedBox(
                            width: constraints.maxWidth >= 800
                                ? (constraints.maxWidth - 16) / 2
                                : constraints.maxWidth,
                            child: Container(
                              margin: const EdgeInsets.only(bottom: 12),
                              padding: const EdgeInsets.all(18),
                              decoration: BoxDecoration(
                                color: Colors.white,
                                border: Border.all(
                                  color: const Color(0xffe3eae7),
                                ),
                                borderRadius: BorderRadius.circular(16),
                              ),
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Row(
                                    children: [
                                      const CircleAvatar(
                                        backgroundColor: Color(0xffe7efdf),
                                        foregroundColor: Color(0xff166b5b),
                                        child: Icon(Icons.person_outline),
                                      ),
                                      const SizedBox(width: 12),
                                      Expanded(
                                        child: Column(
                                          crossAxisAlignment:
                                              CrossAxisAlignment.start,
                                          children: [
                                            Text(
                                              w['name'] as String,
                                              style: const TextStyle(
                                                fontSize: 18,
                                                fontWeight: FontWeight.w700,
                                              ),
                                            ),
                                            Text(
                                              w['id'] as String,
                                              style: const TextStyle(
                                                color: Color(0xff527164),
                                              ),
                                            ),
                                          ],
                                        ),
                                      ),
                                      const Icon(
                                        Icons.lock_outline,
                                        size: 18,
                                        color: Color(0xff527164),
                                      ),
                                    ],
                                  ),
                                  const SizedBox(height: 14),
                                  Text(
                                    'Department · ${detail(w['department'])}',
                                  ),
                                  const SizedBox(height: 6),
                                  Text(
                                    'Assigned location · ${detail(w['location'])}',
                                  ),
                                  const SizedBox(height: 12),
                                  Text(
                                    w['clockedIn'] == true
                                        ? 'Currently clocked in'
                                        : 'Ready to clock in',
                                    style: const TextStyle(
                                      color: Color(0xff166b5b),
                                      fontWeight: FontWeight.w600,
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          ),
                        )
                        .toList(),
                  ),
                ),
              ],
            ),
          ),
        ),
      ],
    );
  }
}
