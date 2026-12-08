import 'package:bio_clock/main.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  testWidgets('staff details are required before opening the camera', (
    tester,
  ) async {
    await tester.pumpWidget(const BioClock());
    expect(find.text('Scan my face'), findsOneWidget);
    await tester.tap(find.text('Enrol'));
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(
      find.text('Start enrolment'),
      150,
      scrollable: find.byType(Scrollable).first,
    );
    await tester.tap(find.widgetWithText(FilledButton, 'Start enrolment'));
    await tester.pumpAndSettle();
    expect(find.text('Enter a staff ID and full name.'), findsOneWidget);
  });
}
