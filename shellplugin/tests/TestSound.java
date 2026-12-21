package com.lushu.plugin;
import java.io.*;
import java.nio.file.*;
public class TestSound {
 public static void main(String[] a) throws Exception {
  File f=new File(a[0]);
  System.out.println(SoundLibrary.describe(f));
  for(int n:new int[]{0,44,SoundLibrary.LIMIT}) {
   Path sample=Files.createTempFile("wavtest",".wav");
   try {
    try(RandomAccessFile out=new RandomAccessFile(sample.toFile(),"rw")){out.setLength(n);}
    try { SoundLibrary.describe(sample.toFile()); throw new AssertionError(n); }
    catch(IOException expected) {}
   } finally { Files.deleteIfExists(sample); }
  }
  System.out.println("invalid cases OK");
 }
}
