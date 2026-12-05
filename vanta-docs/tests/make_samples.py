"""Writes one small made-up document of each kind into the folder given as the first argument.
Needs reportlab, python-docx, openpyxl and python-pptx; LibreOffice (soffice) adds the old .doc/.xls/.ppt/.odp ones."""
import base64, os, shutil, subprocess, sys, zipfile

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
os.chdir(out)

from reportlab.lib import pdfencrypt
from reportlab.lib.pagesizes import letter
from reportlab.pdfgen import canvas


def pdf(name, pages, enc=None):
    c = canvas.Canvas(name, pagesize=letter, encrypt=enc)
    for i in range(pages):
        c.setFont("Helvetica-Bold", 28)
        c.drawString(72, 700, f"Quarterly report page {i + 1}")
        c.setFont("Helvetica", 13)
        for j in range(30):
            c.drawString(72, 660 - j * 18, f"Line {j + 1}: revenue grew while costs stayed flat." + (" Pineapple marker." if i == 6 and j == 3 else ""))
        c.showPage()
    c.save()


pdf("report.pdf", 12)
pdf("locked.pdf", 2, pdfencrypt.StandardEncryption("secret", canPrint=1))

import docx
from docx.shared import RGBColor

d = docx.Document()
d.add_heading("Project Plan", 0)
p = d.add_paragraph("This is the ")
p.add_run("bold").bold = True
p.add_run(" opening paragraph with ")
p.add_run("coloured text").font.color.rgb = RGBColor(0x8B, 0x3D, 0xFF)
d.add_heading("Milestones", 1)
for t in ["Design", "Build", "Test on a real phone"]:
    d.add_paragraph(t, style="List Bullet")
table = d.add_table(rows=4, cols=5)
table.style = "Table Grid"
for i, row in enumerate(table.rows):
    for j, cell in enumerate(row.cells):
        cell.text = f"Row {i + 1} column {j + 1} value"
for i in range(40):
    d.add_paragraph(f"Paragraph {i + 1}. " + "The quick brown fox jumps over the lazy dog. " * 4)
d.save("plan.docx")
shutil.copy("plan.docx", "noext")

import openpyxl

wb = openpyxl.Workbook()
ws = wb.active
ws.title = "Sales"
ws.append(["Region", "Q1", "Q2", "Q3", "Q4", "Total"])
for i in range(1, 2500):
    ws.append([f"Region {i}", i * 10.5, i * 11, i * 12.25, i * 13, f"=SUM(B{i + 1}:E{i + 1})"])
ws.merge_cells("H1:J2")
ws["H1"] = "Merged note"
ws2 = wb.create_sheet("Staff")
ws2.append(["Name", "Role"])
ws2.append(["Ana", "Manager"])
wb.save("sales.xlsx")
wb = openpyxl.Workbook()
wb.active.append(["Item", "Price"])
wb.active.append(["Cake", 4])
wb.save("small.xlsx")

from pptx import Presentation

pr = Presentation()
for i in range(4):
    s = pr.slides.add_slide(pr.slide_layouts[1])
    s.shapes.title.text = f"Slide {i + 1} title"
    s.placeholders[1].text = "First point\nSecond point\nThird point"
pr.save("deck.pptx")

open("notes.txt", "w").write("Shopping list\n\n" + "\n".join(f"{i}. item number {i}" for i in range(1, 200)))
open("readme.md", "w").write("# Title\n\nSome **bold** text and a [link](https://example.com).\n\n- one\n- two\n\n```\ncode block\n```\n\n| a | b |\n|---|---|\n| 1 | 2 |\n<script>window.pwned=1</script>")
open("data.csv", "w").write('name,amount\nA,1\nB,2\n"C, with comma",3\n')
open("data.json", "w").write('{"a":1,"b":[1,2,3],"c":{"d":"e"}}')
open("letter.rtf", "w").write(r"{\rtf1\ansi\deff0{\fonttbl{\f0 Arial;}}{\colortbl;\red0\green0\blue0;}\f0\fs24 Dear Sam,\par This is \b bold\b0  text with caf\'e9 and 舠?quotes舡?.\par Regards{\*\generator Riched20;}}")
png = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAoAAAAKCAYAAACNMs+9AAAAFUlEQVR42mO8+5/hPwMRgHFUIX0VAgBfZRXl0cBVdAAAAABJRU5ErkJggg==")
open("pic.png", "wb").write(png)
open("page.html", "w").write('<h1>Saved page</h1><p>hello</p><script>document.title="ran"</script>')
open("mystery.bin", "wb").write(bytes(range(256)) * 4)

z = zipfile.ZipFile("book.epub", "w")
z.writestr("mimetype", "application/epub+zip")
z.writestr("META-INF/container.xml", '<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
z.writestr("OEBPS/content.opf", '<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><manifest><item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/><item id="i" href="img/p.png" media-type="image/png"/></manifest><spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>')
z.writestr("OEBPS/img/p.png", png)
z.writestr("OEBPS/text/ch1.xhtml", '<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>1</title></head><body><h1>Chapter One</h1><p>It was a dark night. <a href="ch2.xhtml#s">Next</a></p><img src="../img/p.png" alt="pic"/><script>window.pwned=1</script></body></html>')
z.writestr("OEBPS/text/ch2.xhtml", '<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>2</title></head><body><h1 id="s">Chapter Two</h1><p onclick="x()">The morning came.</p></body></html>')
z.close()

z = zipfile.ZipFile("memo.odt", "w")
z.writestr("mimetype", "application/vnd.oasis.opendocument.text")
z.writestr("content.xml", '<?xml version="1.0"?><office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0" xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0" xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0" xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0"><office:automatic-styles><style:style style:name="T1" style:family="text"><style:text-properties fo:font-weight="bold"/></style:style></office:automatic-styles><office:body><office:text><text:h text:outline-level="1">Memo heading</text:h><text:p>Hello <text:span text:style-name="T1">bold world</text:span>.</text:p><table:table><table:table-row><table:table-cell><text:p>A1</text:p></table:table-cell></table:table-row></table:table></office:text></office:body></office:document-content>')
z.close()

z = zipfile.ZipFile("renamed.dat", "w")
z.write("notes.txt", "x")
z.close()

if shutil.which("soffice"):
    for target, src in [("doc", "plan.docx"), ("xls", "small.xlsx"), ("ppt", "deck.pptx"), ("odp", "deck.pptx")]:
        subprocess.run(["soffice", "--headless", "--convert-to", target, src], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
