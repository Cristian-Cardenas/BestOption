import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:bo2/main.dart';

void main() {
  testWidgets('shows overlay controls', (tester) async {
    await tester.pumpWidget(const OverlayApp());
    // Check default tab (Control) has the main controls
    expect(find.text('Servicio overlay'), findsOneWidget);
    expect(find.byIcon(Icons.control_point), findsOneWidget);
  });
}
