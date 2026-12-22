# Tarmoqni qayta o'qitish

Ma'lumot: ochiq Lichess baholash bazasi (CC0), Stockfish tahlillari.
https://huggingface.co/datasets/Lichess/chess-position-evaluations (data_0000, 0001, 0004, 0009 bo'laklari).

```
python3 parquet2txt.py data_0004.parquet data_0009.parquet data_0000.parquet data_0001.parquet | ./convert train.bin
gcc -O3 -march=native -ffast-math -DH=32 -DKB=4 -o train train.c -lm -lpthread
./train train.bin net_float.bin 16 0.002
python3 export.py net_float.bin 32 4 ../../res/net.bin
```

convert.c: `gcc -O3 -march=native -o convert convert.c`. 134,6 mln pozitsiya, 16 davr, ikki yadroda taxminan 14 daqiqa, 4,5 GB xotira.
