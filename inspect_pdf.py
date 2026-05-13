"""Schaut nur kurz, was pdfplumber aus dem PDF holt."""
import sys
import pdfplumber

with pdfplumber.open(sys.argv[1]) as pdf:
    for i, page in enumerate(pdf.pages):
        print(f"=== Page {i+1} text ===")
        print(page.extract_text())
        print(f"=== Page {i+1} tables ===")
        for t in page.extract_tables():
            for row in t:
                print(row)
            print("---")
