import 'package:flutter/material.dart';

/// Attendance input area; additional supported methods can be added here later.
/// Fingerprint is deliberately not offered until a real reader is integrated.
class KioskScanPanel extends StatelessWidget {
  const KioskScanPanel({super.key, required this.tablet, required this.onScan});
  final bool tablet;
  final VoidCallback? onScan;

  Widget card(Widget child, Color color) => Container(
    padding: EdgeInsets.all(tablet ? 32 : 24),
    decoration: BoxDecoration(
      color: color,
      borderRadius: BorderRadius.circular(24),
      border: Border.all(color: const Color(0xffe3eae7)),
    ),
    child: child,
  );

  Widget step(String number, String title, String detail) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 14),
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        CircleAvatar(
          radius: 20,
          backgroundColor: const Color(0xffe7efdf),
          foregroundColor: const Color(0xff166b5b),
          child: Text(number),
        ),
        const SizedBox(width: 14),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                title,
                style: TextStyle(
                  fontSize: tablet ? 20 : 17,
                  fontWeight: FontWeight.w700,
                ),
              ),
              const SizedBox(height: 6),
              Text(
                detail,
                style: TextStyle(
                  fontSize: tablet ? 17 : 15,
                  height: 1.5,
                  color: const Color(0xff527164),
                ),
              ),
            ],
          ),
        ),
      ],
    ),
  );

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, constraints) {
      final compact = tablet && MediaQuery.sizeOf(context).height < 720;
      final scan = card(
        Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            const Text(
              'FACE ATTENDANCE',
              textAlign: TextAlign.center,
              style: TextStyle(
                letterSpacing: 1.5,
                color: Color(0xff527164),
                fontWeight: FontWeight.w700,
              ),
            ),
            SizedBox(height: compact ? 12 : (tablet ? 30 : 20)),
            if (!compact)
              Center(
                child: Container(
                  width: tablet ? 180 : 112,
                  height: tablet ? 180 : 112,
                  decoration: BoxDecoration(
                    border: Border.all(
                      color: const Color(0xff82aa96),
                      width: 2,
                    ),
                    borderRadius: BorderRadius.circular(40),
                    color: const Color(0xfff4f7ef),
                  ),
                  child: Icon(
                    Icons.face_retouching_natural,
                    size: tablet ? 108 : 72,
                    color: const Color(0xff166b5b),
                  ),
                ),
              ),
            const SizedBox(height: 24),
            Text(
              'Ready when you are.',
              textAlign: TextAlign.center,
              style: TextStyle(
                fontSize: tablet ? 34 : 24,
                fontWeight: FontWeight.w800,
                color: const Color(0xff143e36),
              ),
            ),
            const SizedBox(height: 12),
            Text(
              'Tap below to open the front camera.',
              textAlign: TextAlign.center,
              style: TextStyle(fontSize: tablet ? 20 : 16, height: 1.5),
            ),
            const SizedBox(height: 28),
            FilledButton.icon(
              key: const ValueKey('kiosk-scan-button'),
              onPressed: onScan,
              style: FilledButton.styleFrom(
                minimumSize: Size.fromHeight(tablet ? 76 : 56),
                textStyle: TextStyle(
                  fontSize: tablet ? 24 : 18,
                  fontWeight: FontWeight.w700,
                ),
              ),
              icon: Icon(Icons.face, size: tablet ? 30 : 24),
              label: const Text('Scan my face'),
            ),
            const SizedBox(height: 18),
            const Text(
              'Nothing is recorded until you confirm.',
              textAlign: TextAlign.center,
              style: TextStyle(color: Color(0xff527164), height: 1.5),
            ),
          ],
        ),
        const Color(0xffe7efdf),
      );
      final guide = card(
        Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              'Clock in or out',
              style: TextStyle(
                fontSize: tablet ? 26 : 22,
                fontWeight: FontWeight.w700,
                color: const Color(0xff143e36),
              ),
            ),
            const SizedBox(height: 10),
            step(
              '1',
              'Face the tablet',
              'Stand where your face is clearly visible. Use ordinary, even lighting.',
            ),
            step(
              '2',
              'Check your details',
              'Make sure the matched name and staff ID are yours.',
            ),
            step(
              '3',
              'Confirm attendance',
              'Confirm clock-in or clock-out. Cancel if the match is incorrect.',
            ),
            const Divider(height: 32),
            const Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Icon(Icons.offline_bolt_outlined, color: Color(0xff166b5b)),
                SizedBox(width: 12),
                Expanded(
                  child: Text(
                    'Works offline. Attendance is saved here and syncs when this kiosk reconnects. Face data stays on the device.',
                    style: TextStyle(height: 1.5),
                  ),
                ),
              ],
            ),
          ],
        ),
        Colors.white,
      );
      if (constraints.maxWidth >= 800) {
        return Row(
          key: const ValueKey('tablet-scan-columns'),
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(flex: 6, child: scan),
            const SizedBox(width: 24),
            Expanded(flex: 5, child: guide),
          ],
        );
      }
      return Column(children: [scan, const SizedBox(height: 20), guide]);
    },
  );
}
