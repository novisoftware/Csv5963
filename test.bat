@echo off
setlocal
cd /d "%~dp0"

call build.bat
if errorlevel 1 exit /b 1

java -cp bin com.github.novisoftware.csv.CsvRawParserTest
if errorlevel 1 exit /b 1

java -cp bin com.github.novisoftware.csv.CsvFormatTest
if errorlevel 1 exit /b 1

java -cp bin com.github.novisoftware.csv.CsvHeaderTest
if errorlevel 1 exit /b 1

java -cp bin com.github.novisoftware.compress.ColumnarTest
if errorlevel 1 exit /b 1

java -cp bin com.github.novisoftware.compress.CompressorTest
if errorlevel 1 exit /b 1

java -cp bin com.github.novisoftware.compress.DictionaryTest
if errorlevel 1 exit /b 1

java -cp bin com.github.novisoftware.compress.NumericTest
exit /b %errorlevel%
