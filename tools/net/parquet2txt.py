import sys, pyarrow.parquet as pq, pyarrow.csv as pc
o=pc.WriteOptions(include_header=False,delimiter='|',quoting_style='none')
for p in sys.argv[1:]:
    f=pq.ParquetFile(p)
    for i in range(f.num_row_groups):
        pc.write_csv(f.read_row_group(i),sys.stdout.buffer,o)
